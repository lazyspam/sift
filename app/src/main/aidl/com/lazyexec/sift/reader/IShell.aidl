package com.lazyexec.sift.reader;

interface IShell {
    void destroy() = 16777114;
    // Starts the collector. Returns { its stdout, its stdin }; closing stdin stops it.
    ParcelFileDescriptor[] start(in String[] command) = 1;
}
