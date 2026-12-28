package com.nocturne.snow

import com.nocturne.snow.data.safeFileExtension
import com.nocturne.snow.ui.formatFileSize
import org.junit.Assert.assertEquals
import org.junit.Test

class FileFormatTest {

    @Test
    fun `file extension keeps only ascii alnum and falls back to bin`() {
        assertEquals("pdf", safeFileExtension("报告.PDF"))
        assertEquals("jpg", safeFileExtension("a.b.c.JPG"))
        assertEquals("gz", safeFileExtension("archive.tar.gz"))
        assertEquals("bin", safeFileExtension("没有扩展名"))
        assertEquals("bin", safeFileExtension(""))
        assertEquals("bin", safeFileExtension("trailing."))
        assertEquals("bin", safeFileExtension("图.中文"))
        assertEquals("weirdext", safeFileExtension("a.weird-ext!"))
        assertEquals("verylongex", safeFileExtension("a.verylongextension123"))
    }

    @Test
    fun `file size uses bytes and one decimal for larger units`() {
        assertEquals("0 B", formatFileSize(0))
        assertEquals("0 B", formatFileSize(-5))
        assertEquals("512 B", formatFileSize(512))
        assertEquals("1023 B", formatFileSize(1023))
        assertEquals("1.0 KB", formatFileSize(1024))
        assertEquals("1.5 KB", formatFileSize(1536))
        assertEquals("1.0 MB", formatFileSize(1024L * 1024))
        assertEquals("1.5 MB", formatFileSize(1572864))
        assertEquals("1.0 GB", formatFileSize(1024L * 1024 * 1024))
        assertEquals("1.5 GB", formatFileSize(1610612736))
    }
}
