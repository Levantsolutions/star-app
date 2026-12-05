package com.starucation.core.photo

/** The app-private folder where the camera app writes a photo for the app. Never the gallery, never the cache. */
interface ScratchFiles {
    /** Creates an empty file and returns its name. */
    fun create(): String
    fun delete(name: String): Boolean
    fun list(): List<String>
}

/**
 * Keeps a photo on the phone only as long as it takes to read it: the camera's file is deleted as
 * soon as the photo is read, when the person cancels, and any leftover (after a crash) at the next
 * start of the app or of a photo screen.
 */
class PhotoScratch(private val files: ScratchFiles) {
    private val open = mutableSetOf<String>()

    /** A new file for the camera app to write into. */
    fun newCapture(): String = files.create().also { open += it }

    /** The photo was read (or the capture was cancelled): delete its file. */
    fun done(name: String) {
        files.delete(name)
        open -= name
    }

    /** Deletes every file in the folder, including leftovers from an earlier run. Returns how many. */
    fun sweep(): Int {
        val names = files.list()
        names.forEach(files::delete)
        open.clear()
        return names.size
    }

    val pending: Set<String> get() = open.toSet()
}
