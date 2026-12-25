package com.pusios.pots.media

import kotlin.test.Test
import kotlin.test.assertEquals

/** Reference picker keeps the source extension so MIME and upload name stay honest. */
class ReferenceFilesTest {

    @Test
    fun knownExtensionsAreKeptLowercase() {
        assertEquals("png", referenceFileExtension("photo.PNG", isVideo = false))
        assertEquals("jpg", referenceFileExtension("photo.JPG", isVideo = false))
        assertEquals("jpeg", referenceFileExtension("photo.jpeg", isVideo = false))
        assertEquals("webp", referenceFileExtension("photo.webp", isVideo = false))
        assertEquals("mp4", referenceFileExtension("clip.mp4", isVideo = true))
        assertEquals("mov", referenceFileExtension("clip.MOV", isVideo = true))
    }

    @Test
    fun unknownExtensionsFallBackByKind() {
        assertEquals("png", referenceFileExtension("photo.gif", isVideo = false))
        assertEquals("png", referenceFileExtension("no-extension", isVideo = false))
        assertEquals("mp4", referenceFileExtension("clip.webm", isVideo = true))
        assertEquals("mp4", referenceFileExtension("clip", isVideo = true))
    }

    @Test
    fun mimeAndUploadExtensionFollowTheSameTable() {
        assertEquals("image/png", mediaMimeForPath("media/refs/a.png"))
        assertEquals("image/jpeg", mediaMimeForPath("media/refs/a.jpg"))
        assertEquals("image/jpeg", mediaMimeForPath("media/refs/a.JPEG"))
        assertEquals("image/webp", mediaMimeForPath("media/refs/a.webp"))
        assertEquals("video/mp4", mediaMimeForPath("media/refs/a.mp4"))
        assertEquals("video/quicktime", mediaMimeForPath("media/refs/a.mov"))
        assertEquals("application/octet-stream", mediaMimeForPath("media/refs/a.bin"))

        assertEquals("png", fileExtensionForMime("image/png"))
        assertEquals("jpg", fileExtensionForMime("image/jpeg"))
        assertEquals("webp", fileExtensionForMime("image/webp"))
        assertEquals("mp4", fileExtensionForMime("video/mp4"))
        assertEquals("mov", fileExtensionForMime("video/quicktime"))
    }
}
