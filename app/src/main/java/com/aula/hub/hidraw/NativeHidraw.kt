package com.aula.hub.hidraw

object NativeHidraw {
    @Volatile
    private var loaded = false

    fun loadFrom(libraryPath: String) {
        if (!loaded) {
            System.load(libraryPath)
            loaded = true
        }
    }

    external fun nativeOpen(path: String): Int
    external fun nativeClose(fd: Int): Int
    external fun nativeWrite(fd: Int, data: ByteArray, length: Int): Int
    external fun nativeReadPoll(fd: Int, buffer: ByteArray, timeoutMs: Int): Int
    external fun nativeSendFeatureReport(fd: Int, data: ByteArray, length: Int): Int
    external fun nativeReceiveFeatureReport(fd: Int, buffer: ByteArray, length: Int): Int
    external fun nativeGetReportDescriptor(fd: Int): ByteArray?
    external fun nativeGetRawInfo(fd: Int): IntArray?
    external fun nativeStrError(err: Int): String
}
