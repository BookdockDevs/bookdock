package app.bookdock.android.data.server

import java.io.File

/** Owns full-book streaming fallbacks separately from the evictable entry cache. */
internal class TemporaryReadingFiles(private val directory: File) {
    init {
        // The app has one reading store. Files left by an earlier process have no open reader.
        directory.listFiles()?.forEach(::release)
    }

    suspend fun download(write: suspend (File) -> Unit): File {
        directory.mkdirs()
        val file = File.createTempFile("publication-", ".epub", directory)
        try {
            write(file)
            if (file.length() <= 0L) throw ServerException.InvalidResponse("empty_download")
            return file
        } catch (error: Throwable) {
            release(file)
            throw error
        }
    }

    fun release(file: File) {
        if (file.parentFile == directory && file.name.startsWith("publication-") && file.extension == "epub") {
            file.delete()
        }
    }
}
