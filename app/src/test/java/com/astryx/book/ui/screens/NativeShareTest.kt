package com.astryx.book.ui.screens
import com.astryx.book.utils.ShareTarget
import com.astryx.book.utils.SharedFile
import com.astryx.book.utils.Song
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * NativeShare's photos without a song: on a story of several photos where some have one, Share asks
 * about the others first (photosWithoutSong), and "same song for all" puts it on them (songForAll).
 * Videos have no song to ask about; a story with no song at all isn't asked about.
 */
@RunWith(RobolectricTestRunner::class)
class NativeShareTest {

    private fun file(name: String, type: String) = SharedFile(File(name), name, type)
    private val song = MusicChoice(Song("7", "Sunshine", "Lesley Gore", "", 94_000), targetMs = 12_000, startMs = 12_000)
    private fun story() = NativeShare(ShareTarget.STORY,
        listOf(file("0.jpg", "image/jpeg"), file("1.mp4", "video/mp4"), file("2.png", "image/png"), file("3.jpg", "image/jpeg")))

    @Test
    fun withoutAnySong_nothingIsAsked() {
        assertEquals(emptyList<Int>(), story().photosWithoutSong)
    }

    @Test
    fun withASongOnOne_theOtherPhotosAreAskedAbout_notTheVideo() {
        val share = story()
        share.musics[2] = song
        assertEquals(listOf(0, 3), share.photosWithoutSong)
    }

    @Test
    fun theSameSongForAll_goesOnThePhotosWithoutOne() {
        val share = story()
        share.musics[0] = song
        share.songForAll(song)
        assertEquals(listOf(song, null, song, song), share.musics.toList())
        assertEquals(emptyList<Int>(), share.photosWithoutSong)
    }

    @Test
    fun theFeed_isNeverAsked() {
        val share = NativeShare(ShareTarget.FEED, listOf(file("0.jpg", "image/jpeg"), file("1.jpg", "image/jpeg")))
        share.musics[0] = song
        assertEquals(emptyList<Int>(), share.photosWithoutSong)
    }
}
