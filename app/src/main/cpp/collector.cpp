// Sift collector: reads logd (and the kernel log) straight from the source and hands compact
// frames to the app. Runs as the app, as shell (Shizuku) or as root; it never polls on a timer.
//
//   libsift.so stream --lids=0,1,3,4 [--prio=2] [--start=S.NNN] [--kmsg] [--kstart=MS]
//                     [--uids=10123,10200] [--about=com.a,com.b] [--dump]
//     --uids   only lines of these apps, plus system lines that mention a name from --about.
//              Dropped here, so recording one app does not wake Sift for everybody else's lines.
//     --dump   what is there now, then exit
//   libsift.so watch  [--start=S.NNN] [--no-anr]
//   libsift.so probe
//
// Output, little endian: u32 length, u8 type, payload
//   1 line:    u8 buffer, u8 prio, i32 pid, i32 tid, i32 uid, i64 ms, u16 tagLen, tag, message
//   2 dropped: u32 count
//   3 status:  text
// It exits when stdin closes, so it can not outlive the app.
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/inotify.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

#include <string>
#include <unordered_map>
#include <vector>

namespace {

struct Entry {  // logd's logger_entry
    uint16_t len, hdr_size;
    int32_t pid;
    uint32_t tid, sec, nsec, lid, uid;
};

constexpr int kEvents = 2, kStats = 5, kSecurity = 6, kKernel = 8;
constexpr uint32_t kAmAnr = 30008;
constexpr size_t kSoftLimit = 512 << 10, kHardLimit = 2 << 20, kRound = 256 << 10;

std::string out;
size_t outPos = 0;
uint32_t dropped = 0;
int minPrio = 2;
std::vector<int> uids;
std::vector<std::string> about;

size_t pending() { return out.size() - outPos; }

template <class T>
void put(T v) {
    out.append(reinterpret_cast<const char*>(&v), sizeof v);
}

void status(const std::string& s) {
    put<uint32_t>(1 + s.size());
    put<uint8_t>(3);
    out += s;
}

bool wanted(int32_t uid, const char* msg, size_t n) {
    if (uids.empty()) return true;
    for (int u : uids)
        if (u == uid % 100000) return true;
    if (uid % 100000 >= 10000) return false;
    for (auto& a : about)
        if (memmem(msg, n, a.data(), a.size())) return true;
    return false;
}

std::vector<std::string> split(const char* s) {
    std::vector<std::string> v;
    std::string t;
    for (; s && *s; s++) {
        if (*s != ',') {
            t += *s;
            continue;
        }
        if (!t.empty()) v.push_back(t);
        t.clear();
    }
    if (!t.empty()) v.push_back(t);
    return v;
}

void line(uint8_t lid, uint8_t prio, int32_t pid, int32_t tid, int32_t uid, int64_t ms, const char* tag, size_t tagLen,
          const char* msg, size_t msgLen) {
    if (!wanted(uid, msg, msgLen)) return;
    // The app can not keep up: shed the noise first, everything only as the last resort.
    if (pending() > kHardLimit || (pending() > kSoftLimit && prio <= 3)) {
        dropped++;
        return;
    }
    while (msgLen && (msg[msgLen - 1] == '\n' || msg[msgLen - 1] == '\0')) msgLen--;
    if (tagLen > 1024) tagLen = 1024;
    put<uint32_t>(1 + 2 + 12 + 8 + 2 + tagLen + msgLen);
    put<uint8_t>(1);
    put(lid);
    put(prio);
    put(pid);
    put(tid);
    put(uid);
    put(ms);
    put<uint16_t>(tagLen);
    out.append(tag, tagLen);
    out.append(msg, msgLen);
}

/** false when the reader is gone */
bool flush() {
    if (dropped && pending() < kSoftLimit) {
        put<uint32_t>(5);
        put<uint8_t>(2);
        put(dropped);
        dropped = 0;
    }
    while (pending()) {
        ssize_t n = write(1, out.data() + outPos, pending());
        if (n < 0) {
            if (errno == EINTR) continue;
            if (errno == EAGAIN) break;
            return false;
        }
        outPos += n;
    }
    if (!pending()) {
        out.clear();
        outPos = 0;
    } else if (outPos > kSoftLimit) {
        out.erase(0, outPos);
        outPos = 0;
    }
    return true;
}

int logd(const std::string& command) {
    int fd = socket(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    sockaddr_un a{};
    a.sun_family = AF_UNIX;
    strcpy(a.sun_path, "/dev/socket/logdr");
    if (connect(fd, reinterpret_cast<sockaddr*>(&a), sizeof a) ||
        write(fd, command.data(), command.size()) != static_cast<ssize_t>(command.size())) {
        int e = errno;
        close(fd);
        errno = e;
        return -1;
    }
    return fd;
}

// ---- the binary "events" buffer

const std::string& eventTag(uint32_t id) {
    static std::unordered_map<uint32_t, std::string> names;
    if (names.empty()) {
        if (FILE* f = fopen("/system/etc/event-log-tags", "re")) {
            char l[1024], n[256];
            unsigned v;
            while (fgets(l, sizeof l, f))
                if (sscanf(l, "%u %255s", &v, n) == 2) names[v] = n;
            fclose(f);
        }
        names[0] = "event";
    }
    auto it = names.find(id);
    return it != names.end() ? it->second : (names[id] = std::to_string(id));
}

bool eventValue(const uint8_t*& p, const uint8_t* end, std::string& s, int depth) {
    if (p >= end || depth > 8) return false;
    char b[40];
    switch (*p++) {
        case 0: {
            int32_t v;
            if (end - p < 4) return false;
            memcpy(&v, p, 4);
            p += 4;
            s += std::to_string(v);
            return true;
        }
        case 1: {
            int64_t v;
            if (end - p < 8) return false;
            memcpy(&v, p, 8);
            p += 8;
            s += std::to_string(v);
            return true;
        }
        case 2: {
            uint32_t n;
            if (end - p < 4) return false;
            memcpy(&n, p, 4);
            p += 4;
            bool whole = n <= static_cast<size_t>(end - p);
            if (!whole) n = end - p;
            s.append(reinterpret_cast<const char*>(p), n);
            p += n;
            return whole;
        }
        case 3: {
            if (p >= end) return false;
            int n = *p++;
            s += '[';
            for (int i = 0; i < n; i++) {
                if (i) s += ',';
                if (!eventValue(p, end, s, depth + 1)) {
                    s += ']';
                    return false;
                }
            }
            s += ']';
            return true;
        }
        case 4: {
            float v;
            if (end - p < 4) return false;
            memcpy(&v, p, 4);
            p += 4;
            snprintf(b, sizeof b, "%g", v);
            s += b;
            return true;
        }
    }
    return false;
}

/** One logd packet. onlyAnr: from the events buffer keep nothing but am_anr. */
void packet(const char* buf, size_t n, bool onlyAnr) {
    Entry e;
    if (n < sizeof e) return;
    memcpy(&e, buf, sizeof e);
    if (e.hdr_size < sizeof e || e.hdr_size > n) return;
    const char* m = buf + e.hdr_size;
    size_t len = std::min<size_t>(e.len, n - e.hdr_size);
    int64_t ms = int64_t(e.sec) * 1000 + e.nsec / 1000000;
    if (e.lid == kEvents || e.lid == kStats || e.lid == kSecurity) {
        uint32_t id;
        if (len < 4) return;
        memcpy(&id, m, 4);
        if (onlyAnr && id != kAmAnr) return;
        if (!onlyAnr && minPrio > 4) return;  // events count as Info
        std::string s;
        auto p = reinterpret_cast<const uint8_t*>(m) + 4;
        eventValue(p, reinterpret_cast<const uint8_t*>(m) + len, s, 0);
        const std::string& t = eventTag(id);
        line(e.lid, 4, e.pid, e.tid, e.uid, ms, t.data(), t.size(), s.data(), s.size());
        return;
    }
    if (len < 2 || m[0] < minPrio) return;
    const char* tag = m + 1;
    size_t tagLen = strnlen(tag, len - 1);
    size_t at = std::min(len, 1 + tagLen + 1);
    line(e.lid, m[0], e.pid, e.tid, e.uid, ms, tag, tagLen, m + at, len - at);
}

/** Reads what is waiting. false = logd closed the connection. */
bool drain(int fd, bool onlyAnr, uint64_t& seen) {
    static char buf[8192] __attribute__((aligned(8)));
    for (size_t start = pending(), rounds = 0; pending() < start + kRound && rounds < 20000; rounds++) {
        ssize_t n = recv(fd, buf, sizeof buf, MSG_DONTWAIT);
        if (n > 0) {
            seen++;
            packet(buf, n, onlyAnr);
            continue;
        }
        if (n < 0 && errno == EINTR) continue;
        return n < 0 && errno == EAGAIN;
    }
    return true;
}

/**
 * Android 13+: when the user (or the system, for an app in the background) refuses log access, logd
 * does not say so. It just sends the app's own lines. The main and system buffers always hold lines
 * of others, so look there. Waits while Android shows its question.
 */
bool allowed() {
    if (getuid() < 10000) return true;
    int d = logd("dumpAndClose lids=0,3 tail=400");
    if (d < 0) return false;
    static char b[8192] __attribute__((aligned(8)));
    bool others = false;
    while (!others) {
        pollfd p[] = {{0, 0, 0}, {d, POLLIN, 0}};
        if (poll(p, 2, -1) < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (p[0].revents & (POLLHUP | POLLERR | POLLNVAL)) break;
        if (!p[1].revents) continue;
        ssize_t n = recv(d, b, sizeof b, MSG_DONTWAIT);
        if (n <= 0) {
            if (n < 0 && (errno == EINTR || errno == EAGAIN)) continue;
            break;
        }
        Entry e;
        if (static_cast<size_t>(n) < sizeof e) continue;
        memcpy(&e, b, sizeof e);
        others = e.uid != getuid();
    }
    close(d);
    return others;
}

// ---- the kernel log

int64_t nowMs(clockid_t c) {
    timespec t;
    clock_gettime(c, &t);
    return int64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000;
}

void drainKernel(int fd, int64_t after) {
    static char buf[8192 + 1];
    int64_t boot = nowMs(CLOCK_REALTIME) - nowMs(CLOCK_MONOTONIC);
    for (size_t start = pending(); pending() < start + kRound;) {
        ssize_t n = read(fd, buf, sizeof buf - 1);
        if (n < 0) {
            if (errno == EINTR) continue;
            if (errno == EPIPE) {
                dropped++;
                continue;
            }  // overwritten before we got there
            return;
        }
        if (n == 0) return;
        buf[n] = 0;
        unsigned prio;
        unsigned long long seq, us;
        if (sscanf(buf, "%u,%llu,%llu", &prio, &seq, &us) != 3) continue;
        char* m = strchr(buf, ';');
        if (!m) continue;
        m++;
        if (char* nl = strchr(m, '\n')) *nl = 0;  // key=value metadata follows
        int64_t ms = boot + int64_t(us / 1000);
        if (ms <= after) continue;
        static const uint8_t levels[] = {7, 7, 7, 6, 5, 4, 4, 3};
        uint8_t p = levels[prio & 7];
        if (p < minPrio) continue;
        const char* colon = strstr(m, ": ");
        size_t t = colon ? colon - m : 0;
        bool named = t > 0 && t <= 40 && !memchr(m, ' ', t);
        const char* tag = named ? m : "kernel";
        const char* msg = named ? colon + 2 : m;
        line(kKernel, p, 0, 0, 0, ms, tag, named ? t : 6, msg, strlen(msg));
    }
}

const char* arg(int c, char** v, const char* name) {
    size_t n = strlen(name);
    for (int i = 2; i < c; i++)
        if (!strncmp(v[i], name, n)) return v[i] + n;
    return nullptr;
}

int probe() {
    int l = logd("dumpAndClose lids=0 tail=1");
    int k = open("/dev/kmsg", O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    char b[8192];
    bool kernel = k >= 0 && (read(k, b, sizeof b) >= 0 || errno == EAGAIN || errno == EPIPE);
    int i = inotify_init1(IN_CLOEXEC);
    status("uid=" + std::to_string(getuid()) + " logd=" + (l >= 0 ? "1" : "0") + " kernel=" + (kernel ? "1" : "0") +
           " anr=" + (inotify_add_watch(i, "/data/anr", IN_CREATE) >= 0 ? "1" : "0"));
    flush();
    return 0;
}

}  // namespace

int main(int argc, char** argv) {
    signal(SIGPIPE, SIG_IGN);
    setpriority(PRIO_PROCESS, 0, 10);
    std::string mode = argc > 1 ? argv[1] : "";
    if (mode == "probe") return probe();
    bool watch = mode == "watch";
    if (!watch && mode != "stream") {
        fprintf(stderr, "usage: stream|watch|probe\n");
        return 2;
    }

    fcntl(1, F_SETFL, fcntl(1, F_GETFL) | O_NONBLOCK);
    if (const char* p = arg(argc, argv, "--prio=")) minPrio = atoi(p);
    for (auto& u : split(arg(argc, argv, "--uids="))) uids.push_back(atoi(u.c_str()));
    about = split(arg(argc, argv, "--about="));
    bool dump = !watch && arg(argc, argv, "--dump");
    std::string lids = watch ? "4" : arg(argc, argv, "--lids=") ? arg(argc, argv, "--lids=") : "0,3,4";
    std::string start = arg(argc, argv, "--start=") ? arg(argc, argv, "--start=") : "";

    // ANRs: wake on a new trace file where that is allowed, else pick them out of the events buffer.
    int traces = -1;
    if (watch && !arg(argc, argv, "--no-anr")) {
        traces = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
        if (inotify_add_watch(traces, "/data/anr", IN_CREATE | IN_MOVED_TO) < 0) {
            close(traces);
            traces = -1;
            lids = "2,4";
        }
    }
    int64_t anrFrom = nowMs(CLOCK_REALTIME);

    int kernel = -1;
    int64_t kernelAfter = arg(argc, argv, "--kstart=") ? atoll(arg(argc, argv, "--kstart=")) : 0;
    if (!watch && arg(argc, argv, "--kmsg")) {
        kernel = open("/dev/kmsg", O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (kernel < 0) status("kernel-denied");
    }
    int log = -1;
    if (!lids.empty()) {
        log = logd(std::string(dump ? "dumpAndClose" : "stream") + " lids=" + lids +
                   (start.empty() ? "" : " start=" + start));
        if (log < 0) {
            status(std::string("logd-failed ") + strerror(errno));
            flush();
            return 3;
        }
        if (!allowed()) {
            status("logd-denied");
            flush();
            return 3;
        }
    }
    status("ready");

    uint64_t seen = 0;
    while (true) {
        if (!flush()) return 0;
        pollfd p[] = {
            {0, 0, 0}, {pending() ? 1 : -1, POLLOUT, 0}, {log, POLLIN, 0}, {kernel, POLLIN, 0}, {traces, POLLIN, 0}};
        if (poll(p, 5, -1) < 0) {
            if (errno == EINTR) continue;
            return 1;
        }
        if (p[0].revents & (POLLHUP | POLLERR | POLLNVAL)) return 0;
        if (!((p[2].revents | p[3].revents | p[4].revents))) continue;
        usleep(watch ? 250000 : 50000);  // let a burst gather: one wake-up instead of hundreds
        if (p[4].revents) {
            char b[4096];
            while (read(traces, b, sizeof b) > 0) {
            }
            char s[64];
            snprintf(s, sizeof s, "%lld.%03lld000000", (long long)(anrFrom / 1000), (long long)(anrFrom % 1000));
            anrFrom = nowMs(CLOCK_REALTIME);
            int d = logd(std::string("dumpAndClose lids=2 start=") + s);
            uint64_t n = 0;
            if (d >= 0) {
                pollfd q{d, POLLIN, 0};
                while (poll(&q, 1, 3000) > 0 && drain(d, true, n)) {
                }
                close(d);
            }
        }
        if (p[3].revents) drainKernel(kernel, kernelAfter);
        if (p[2].revents && !drain(log, watch, seen)) {
            if (!dump) status(seen ? "logd-closed" : "logd-denied");
            fcntl(1, F_SETFL, fcntl(1, F_GETFL) & ~O_NONBLOCK);
            flush();
            return dump ? 0 : 3;
        }
    }
}
