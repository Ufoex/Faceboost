package com.astryx.book
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astryx.book.notifications.Posting
import com.astryx.book.notifications.PostingService
import com.astryx.book.ui.screens.MusicChoice
import com.astryx.book.ui.screens.NativeShare
import com.astryx.book.ui.screens.ShareMediaJsTest
import com.astryx.book.ui.screens.shareMediaScript
import com.astryx.book.ui.screens.StoryLayoutJsTest
import com.astryx.book.utils.ShareMediaQueue
import com.astryx.book.utils.SharedFile
import com.astryx.book.utils.ShareTarget
import com.astryx.book.utils.Song
import com.astryx.book.utils.SongStart
import com.astryx.book.utils.StoryTextLayer
import com.eepiemi.materialbook.R
import kotlinx.coroutines.runBlocking
import com.eepiemi.materialbook.data.local.SettingsDataStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URLDecoder

/**
 * Sharing photos into Facebook from another app (the gallery's share sheet), through each of the
 * app's share targets: the files are taken in, and the right Facebook page opens for them, in
 * the right view (Feed, profile picture and groups in the main view; Story and Reel in the
 * Messages layer, Facebook's desktop creators). Story and Feed show the app's own share screen
 * first (NativeShareScreen), whose Edit in Facebook leads to those pages as before, and whose Share
 * hands the files to them as an auto share. What the pages then do with the files is
 * ShareMediaJsTest's (and the live check's, for Feed).
 *
 * No login here: the pages may be Facebook's login page with the page asked for in its address,
 * which is why addresses are checked decoded.
 */
@RunWith(AndroidJUnit4::class)
class ShareIntoFacebookTest {

    private val app = AppHarness()

    @Before
    fun setUp() {
        File(app.context.filesDir, "datastore").deleteRecursively()
        ShareMediaQueue.clear()
        NativeShareController.clear()
        // An auto share never presses Facebook's Share or Post here: on a logged-in device the real
        // creator and composer are there (made sure of in the script itself).
        ShareMediaQueue.noPress = true
        assertTrue("an auto share's script would press Facebook's Share",
            shareMediaScript(app.context.resources, ShareTarget.STORY).contains("window.__astryxShareNoPress = true;"))
        // Posting asks for it, and Android's dialog over the app hid the posting bar (CI).
        allowNotifications()
    }

    @After
    fun tearDown() {
        app.finish()
        ShareMediaQueue.clear()
        ShareMediaQueue.noPress = false
        NativeShareController.clear()
        File(app.context.filesDir, "datastore").deleteRecursively()
    }

    private fun photo(name: String): Uri = app.servedUri(app.servedFile(name, app.picture()))

    // Reels take videos only; the file's content doesn't matter until Facebook reads it.
    private fun video(name: String): Uri = app.servedUri(app.servedFile(name, ByteArray(2048) { it.toByte() }))

    // Shared to [alias]; through the native share screen's Edit in Facebook where it shows one,
    // unless [edit] is false (the screen itself tested, or no share taken).
    private fun share(
        alias: String,
        vararg uris: Uri,
        type: String = "image/png",
        flags: Int = 0,
        edit: Boolean = alias == "ShareToStory" || alias == "ShareToFeed",
    ) {
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.toList()))
        }
        app.start(
            intent.setComponent(ComponentName(app.context.packageName, "com.eepiemi.materialbook.$alias"))
                .setType(type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or flags)
        )
        if (edit) app.editInFacebook()
    }

    // The app is there, its start page asked for, and a while has passed: time enough for a share
    // to have been copied in.
    private fun awaitStartPage() {
        assertTrue(app.waitFor(20_000) { app.webViews().isNotEmpty() && app.url(app.mainWebView()).isNotEmpty() })
        Thread.sleep(4000)
    }

    @Test
    fun aShareHandedOverAgainFromRecents_isntTakenAgain() {
        // Opened from Recents after Back closed it, the app is created with the share it was first
        // started with, marked as coming from history: an old share's photos went to the composer
        // again (or, their permission gone, the app said there was nothing to share).
        val shares = ShareMediaQueue.id
        share("ShareToFeed", photo("old.png"), flags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY, edit = false)
        awaitStartPage()
        assertEquals("the old share was taken again", shares, ShareMediaQueue.id)
        assertFalse("the old share opened the composer", decoded(app.url(app.mainWebView())).contains("/composer"))
    }

    @Test
    fun anAppCreatedAgain_doesntTakeItsShareASecondTime() {
        // Android creates the activity again with the same share (a change of font size or
        // language, or coming back once its process was killed): the photos were copied and
        // offered to the page a second time.
        share("ShareToFeed", photo("once.png"))
        assertOpens(ShareTarget.FEED, inLayer = false, path = "/composer")
        // Counted by the queue's share number: logged in, the composer takes the files at once.
        val shares = ShareMediaQueue.id
        val first = app.activity()
        app.onActivity { it.recreate() }
        assertTrue("the app was never created again", app.waitFor(15_000) { app.activity().let { it != null && it !== first } })
        awaitStartPage()
        assertEquals("the share was taken a second time", shares, ShareMediaQueue.id)
    }

    private fun decoded(url: String) = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)

    private fun assertOpens(target: ShareTarget, inLayer: Boolean, path: String) {
        assertTrue("the shared photo never reached the share queue for $target", app.waitFor(15_000) {
            ShareMediaQueue.pending(target)
        })
        assertTrue({ "$target never opened $path${if (inLayer) " in the Messages layer" else " in the main view"}" }, app.waitFor(20_000) {
            val webView = if (inLayer) app.layerWebView() else app.mainWebView()
            webView != null && decoded(app.url(webView)).contains(path)
        })
        if (!inLayer) assertTrue("$target opened the Messages layer", app.webViews().size == 1)
    }

    // The story creator laid out by story_layout.js (StoryLayoutJsTest's), its photo shown.
    private fun openCreator(): android.webkit.WebView {
        share("ShareToStory", photo("story.png"))
        assertOpens(ShareTarget.STORY, inLayer = true, path = "/stories/create")
        ShareMediaQueue.clear()
        val layer = app.layerWebView()!!
        // Logged out (CI), the real creator went on redirecting under the test page: a late move to
        // the stories page then counted as the story posted.
        app.keepOffTheNetwork(layer)
        app.loadPage(STORY_CREATE_URL, CREATOR, layer)
        assertTrue("story_layout.js never marked Discard / Share", app.waitFor {
            app.eval("!!document.querySelector('[data-astryx-story=\"actions\"]')", layer) == "true"
        })
        return layer
    }

    // Facebook's Share to story while the story posts (aria-busy, read on the emulator 2026-11-02).
    private fun setPosting(layer: android.webkit.WebView, posting: Boolean) = app.eval(
        "var share = document.querySelectorAll('#actions [role=\"button\"]')[1];" +
            "share.setAttribute('aria-busy', '$posting'); share.setAttribute('aria-disabled', '$posting'); 1",
        layer
    )

    @Suppress("DEPRECATION") // getRunningServices still lists the app's own services
    private fun postingNotificationShows(): Boolean =
        app.context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == PostingService::class.java.name && it.foreground }

    private fun tapPostingNotification() = app.start(Posting.ACTION_SHOW)

    private companion object {
        // A text-story background, as the creator's page preloads them (2026-11-03), and a story photo.
        const val BACKGROUND = "https://scontent.ftlv19-3.fna.fbcdn.net/v/t39.10873-6/51627537_2013736385406998_2008135126298394624_n.jpg?_nc_cat=108"
        const val PHOTO = "https://scontent.ftlv19-1.fna.fbcdn.net/v/t39.30808-6/603899071_71060694897844_31727812138_n.jpg"
        const val CREATOR = "<html><head><meta name='viewport' content='width=device-width, initial-scale=1'></head><body>" +
            StoryLayoutJsTest.CREATOR + "<script>window.__showFrame(); window.__testPage = true;</script></body></html>"
        const val STORY_CREATE_URL = "https://www.facebook.com/stories/create/"
        const val PAGE =
            "<html><head><meta name='viewport' content='width=device-width, initial-scale=1'></head>" +
                "<body><p>test page</p><script>window.__testPage = true;</script></body></html>"
        // Facebook's stories page as Share moves to it: the Your story card, with the Add to story
        // link drawn over it (see OpenOwnStoryJsTest).
        const val STORIES_PAGE =
            "<html><head><meta name='viewport' content='width=device-width, initial-scale=1'></head>" +
                "<body style='margin:0'><div role='navigation' style='width:360px'><div style='position:relative'>" +
                "<div role='button' onclick=\"window.__opened='own'\" style='margin:8px;width:344px;height:76px'>Me 1m</div>" +
                "<div style='position:absolute;top:8px;right:16px'>" +
                "<a href='/stories/create/' style='display:block;width:60px;height:60px'>+</a></div></div></div>" +
                "<script>window.__testPage = true;</script></body></html>"
    }

    @Test
    fun toFeed_opensTheComposer() {
        share("ShareToFeed", photo("feed.png"))
        assertOpens(ShareTarget.FEED, inLayer = false, path = "/composer")
    }

    @Test
    fun severalPhotosToFeed_areAllTakenIn() {
        share("ShareToFeed", photo("one.png"), photo("two.png"))
        assertOpens(ShareTarget.FEED, inLayer = false, path = "/composer")
        assertTrue("the first photo is missing", ShareMediaQueue.take(ShareTarget.FEED) != null)
        assertTrue("the second photo is missing", ShareMediaQueue.take(ShareTarget.FEED) != null)
    }

    @Test
    fun toFeed_withHomeShowing_opensTheComposerFromHomesBox_withARealTap_thatBackGoesBackFrom() {
        // No load of /composer/ (Facebook's server would draw all of Home's feed first): the app taps
        // Home's box, a real tap, so Back's history keeps the composer's entry (from a script's
        // click(), Chromium's Back skipped it and left the app).
        app.start()
        app.loadPage(
            "https://m.facebook.com/",
            "<html><body>${ShareMediaJsTest.homePage()}<script>${ShareMediaJsTest.PHOTO_ICON} ${ShareMediaJsTest.ADD_PHOTO_ICON}" +
                "document.getElementById('field').addEventListener('click', function () {" +
                "  window.__realTap = !!(navigator.userActivation && navigator.userActivation.isActive); });" +
                "document.getElementById('in').addEventListener('change', function (e) { window.__taken = e.target.files.length; });" +
                "window.__testPage = true;</script></body></html>",
            asHistory = true,
        )
        share("ShareToFeed", photo("feed.png"))

        assertTrue({ "the composer opened from Home never took the photo (${app.eval("location.pathname")})" }, app.waitFor(15_000) {
            app.eval("window.__taken === 1 && location.pathname === '/composer/' && !!window.__testPage") == "true"
        })
        assertEquals("the box's tap wasn't a real one", "true", app.eval("window.__realTap"))
        app.pressBack()
        assertTrue({ "Back didn't go back to Home (${app.eval("location.pathname")})" }, app.waitFor {
            app.eval("location.pathname") == "\"/\""
        })
        assertFalse("Back left the app", app.isInBackground())
    }

    // A story or feed share shows the app's own share screen first. For a story, Facebook's creator
    // loads out of sight under it meanwhile (its text-story backgrounds skipped), and gets nothing
    // before Share.
    @Test
    fun toYourStory_showsTheShareScreen_withTheCreatorLoadingUnderIt() {
        share("ShareToStory", photo("story.png"), edit = false)
        val shared = app.nativeShare()
        assertEquals(ShareTarget.STORY, shared.target)
        assertEquals(1, shared.files.size)
        assertTrue("the share screen's Share to story isn't on screen", app.waitFor { app.textShown(string(R.string.native_share_share_story)) })
        assertTrue("the creator never loaded under the share screen", app.waitFor(20_000) {
            app.layerWebView()?.let { decoded(app.url(it)).contains("/stories/create") } == true
        })
        assertFalse("the creator was given the photo before Share", ShareMediaQueue.pending(ShareTarget.STORY))
        assertFalse("the creator is on screen (and takes Back) under the share screen", app.layerOpen())
        assertEquals("a background was loaded under the share screen", 204, app.clientAnswer(app.layerWebView()!!, BACKGROUND)?.statusCode)
    }

    // The share screen turned off (Settings, Sharing): Facebook's own creator straight away, as before
    // it, for when Facebook's pages change under the screen.
    @Test
    fun withTheShareScreenOff_aStoryOpensFacebooksCreator_straightAway() {
        // On again after: the open DataStore keeps it in memory past the files setUp deletes.
        runBlocking { SettingsDataStore(app.context).setNativeShare(false) }
        try {
            share("ShareToStory", photo("story.png"), edit = false)
            assertOpens(ShareTarget.STORY, inLayer = true, path = "/stories/create")
            assertTrue("the share screen showed with its setting off", NativeShareController.current == null)
        } finally {
            runBlocking { SettingsDataStore(app.context).setNativeShare(true) }
        }
    }

    @Test
    fun toFeed_showsTheShareScreen_andLeavesThePageAsItIs() {
        share("ShareToFeed", photo("feed.png"), edit = false)
        assertEquals(ShareTarget.FEED, app.nativeShare().target)
        Thread.sleep(3000)
        assertFalse("the composer opened before Post", decoded(app.url(app.mainWebView())).contains("/composer"))
        assertEquals("a feed share opened the Messages layer", 1, app.webViews().size)
    }

    // Back (as the close button): the share given up, and the app back to the app it came from.
    @Test
    fun backOnTheShareScreen_givesTheShareUp_andGoesBackToTheSharingApp() {
        share("ShareToStory", photo("story.png"), edit = false)
        app.nativeShare()
        assertTrue(app.waitFor(20_000) { app.layerWebView() != null })
        app.pressBack()
        assertTrue("Back didn't send the app back to the sharing app", app.waitFor { app.isInBackground() })
        assertTrue("the share screen stayed", NativeShareController.current == null)
        assertFalse("the creator still waits for the share", ShareMediaQueue.preparing(ShareTarget.STORY))
    }

    // The music picker (♪): Facebook adds music only to a story in its editor, so the photo goes to
    // the creator, which stays under the share screen (shown, for the focus its music search needs,
    // but covered): Back is still the screen's, which gives the share up.
    @Test
    fun theMusicPicker_handsThePhotoToTheCreator_underTheScreen_whoseBackStaysTheScreens() {
        share("ShareToStory", photo("story.png"), edit = false)
        val shared = app.nativeShare()
        assertTrue("the creator never loaded under the share screen", app.waitFor(20_000) { app.layerWebView() != null })
        app.onActivity { it.nativeShare.onMusic(0) }
        assertTrue("the photo never went to the creator for its music", app.waitFor { shared.staged != null })
        assertTrue("the share's files weren't kept for the music picker", ShareMediaQueue.keepFiles)
        assertTrue("the creator isn't under the share screen", app.waitFor { app.layerOpen() })
        app.pressBack()
        assertTrue("Back went to the creator, not the share screen", app.waitFor { app.isInBackground() })
        assertTrue(NativeShareController.current == null)
    }

    // Share once the photo's in the editor: only Facebook's Share to story pressed (press only), with
    // the photo's alternative text; Remove music takes the photo back (the creator loaded again, out
    // of sight, the texts free again).
    @Test
    fun aStoryWithMusic_isOnlyPressedOnShare_andRemovingTheMusicTakesThePhotoBack() {
        share("ShareToStory", photo("story.png"), edit = false)
        val shared = app.nativeShare()
        assertTrue(app.waitFor(20_000) { app.layerWebView() != null })
        app.onActivity { it.nativeShare.onMusic(0) }
        assertTrue(app.waitFor { shared.staged != null })
        val name = shared.staged
        app.onActivity { it.nativeShare.onRemoveMusic() }
        assertTrue("the photo was kept after the music was removed", shared.staged == null && shared.music == null)
        assertTrue("the creator wasn't loaded again for the share", app.waitFor { ShareMediaQueue.preparing(ShareTarget.STORY) })
        assertTrue("the creator stayed on screen after the music was removed", app.waitFor { !app.layerOpen() })

        app.onActivity { it.nativeShare.onMusic(0) }
        assertTrue(app.waitFor { shared.staged != null })
        app.onActivity {
            shared.altTexts[0] = "A test photo"
            it.nativeShare.onShare()
        }
        assertTrue({ "Share didn't only press Facebook's Share (pressOnly ${ShareMediaQueue.pressOnly}, staged ${shared.staged})" },
            app.waitFor { ShareMediaQueue.auto && ShareMediaQueue.pressOnly == shared.staged })
        assertEquals("A test photo", ShareMediaQueue.altTexts[shared.staged])
        assertTrue("the staged photo's name changed: $name, ${shared.staged}", name == shared.staged)
    }

    // A story of several photos (♪ on each): the picker works on the photo on screen, the creator
    // loaded again for another one; Share hands each photo's song along by its name (put in as its
    // story comes), not only pressing the creator the picker used, and the texts stay free.
    @Test
    fun aStoryOfSeveralPhotos_hasASongPerPhoto_handedAlongOnShare() {
        share("ShareToStory", photo("one.png"), photo("two.png"), edit = false)
        val shared = app.nativeShare()
        assertTrue(app.waitFor(20_000) { app.layerWebView() != null })
        app.onActivity { it.nativeShare.onMusic(1) }
        assertTrue("the second photo never went to the creator for its music", app.waitFor { shared.stagedPage == 1 })
        val song = Song("7", "Sunshine", "Lesley Gore", "", 94_000)
        app.onActivity { shared.musics[1] = MusicChoice(song, targetMs = 12_000, startMs = 12_000) }
        app.onActivity { it.nativeShare.onMusic(0) }
        assertTrue("the first photo didn't take the second's place in the creator", app.waitFor { shared.stagedPage == 0 })
        assertEquals("the picker isn't on the first photo", null, shared.music)
        app.onActivity { it.nativeShare.onShare() }
        assertTrue({ "Share didn't hand the second photo's song along (${ShareMediaQueue.songs}, pressOnly ${ShareMediaQueue.pressOnly})" },
            app.waitFor { ShareMediaQueue.auto && ShareMediaQueue.pressOnly == null && ShareMediaQueue.songs.isNotEmpty() })
        assertEquals(mapOf(shared.files[1].name to SongStart(song, 12_000)), ShareMediaQueue.songs)
    }

    // A story of several photos with a song on the first only: Share asks first (each photo's own ♪
    // wasn't seen: the swipe to the others wasn't, the user's report 2026-11-30), and "Use … for all"
    // hands the song along for every photo's story.
    @Test
    fun aStoryWithASongOnSomePhotos_asksFirst_andTheSameSongGoesOnAll() {
        share("ShareToStory", photo("one.png"), photo("two.png"), photo("three.png"), edit = false)
        val shared = app.nativeShare()
        val song = Song("7", "Sunshine", "Lesley Gore", "", 94_000)
        app.onActivity { shared.musics[0] = MusicChoice(song, targetMs = 12_000, startMs = 12_000) }
        assertTrue(app.waitFor { app.tapText(string(R.string.native_share_share_story)) })
        assertTrue("Share didn't ask about the photos without a song",
            app.waitFor { app.textShown(string(R.string.native_share_songs_missing_title)) })
        assertFalse("Share went on without asking", ShareMediaQueue.auto)
        assertTrue(app.tapText(string(R.string.native_share_songs_same, song.title)))
        assertTrue({ "the song didn't go along for every photo (${ShareMediaQueue.songs})" },
            app.waitFor { ShareMediaQueue.auto && ShareMediaQueue.songs.size == 3 })
        assertEquals(setOf(SongStart(song, 12_000)), ShareMediaQueue.songs.values.toSet())
    }

    // An activity created again (font size, language) shows the same share, its text kept.
    @Test
    fun theShareScreen_staysThroughTheActivityCreatedAgain() {
        share("ShareToFeed", photo("feed.png"), edit = false)
        val shared = app.nativeShare()
        app.onActivity { shared.caption = "kept" }
        val first = app.activity()
        app.onActivity { it.recreate() }
        assertTrue("the app was never created again", app.waitFor(15_000) { app.activity().let { it != null && it !== first } })
        assertTrue("the share was lost", app.nativeShare() === shared)
        assertEquals("kept", app.onActivity { shared.caption })
    }

    // Share: the photos, texts drawn on them, go to Facebook's page as an auto share (share_media.js
    // presses Facebook's own Share, ShareMediaJsTest); once it's posting, the app goes back to the
    // sharing app.
    @Test
    fun shareOnTheShareScreen_handsThePhotoWithItsTextOver_andGoesBackOncePosting() {
        share("ShareToStory", photo("story.png"), edit = false)
        val shared = app.nativeShare()
        // The creator, a test page that takes nothing: the photo stays in the queue to be read here.
        assertTrue("the creator never loaded under the share screen", app.waitFor(20_000) { app.layerWebView() != null })
        val layer = app.layerWebView()!!
        app.keepOffTheNetwork(layer)
        app.loadPage(STORY_CREATE_URL, PAGE, layer)
        app.onActivity {
            shared.texts[0] = listOf(StoryTextLayer("Hi"))
            shared.altTexts[0] = " A test photo "
            shared.aiLabel = true
            it.nativeShare.onShare()
        }
        assertTrue("Share didn't hand the photo over as an auto share", app.waitFor { ShareMediaQueue.auto && ShareMediaQueue.pending(ShareTarget.STORY) })
        val given = ShareMediaQueue.take(ShareTarget.STORY)
        assertTrue("the photo went without its text drawn on it: ${given?.name}", given?.name?.endsWith("_text.jpg") == true)
        // Its alternative text under the name the page gets the drawn photo by, and the AI label.
        assertEquals("A test photo", ShareMediaQueue.altTexts[given?.name])
        assertTrue("the AI label didn't go with the share", ShareMediaQueue.aiLabel)
        assertTrue("no \"Sharing\" over the share screen", app.waitFor { app.textShown(string(R.string.native_share_sharing_story)) })
        app.onActivity { Posting.started(it, Posting.Kind.STORY) }
        try {
            assertTrue("the app stayed once the story was posting", app.waitFor { app.isInBackground() })
            assertTrue("the share screen stayed", NativeShareController.current == null)
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { Posting.ended(app.context, Posting.Kind.STORY, Posting.Outcome.FAILED, notify = false) }
        }
    }

    // Facebook's page couldn't post it (share_media.js "failed"): said on the screen, whose Edit in
    // Facebook then leaves the page to the user.
    @Test
    fun aShareFacebooksPageCouldntPost_isSaid_andEditInFacebookShowsThePage() {
        share("ShareToFeed", photo("feed.png"), edit = false)
        val shared = app.nativeShare()
        app.onActivity { it.nativeShare.onShare() }
        assertTrue(app.waitFor { ShareMediaQueue.auto })
        ShareMediaQueue.failed()
        assertTrue("the failure wasn't shown", app.waitFor { shared.phase == NativeShare.Phase.FAILED })
        assertTrue(app.waitFor { app.textShown(string(R.string.native_share_failed)) })
        app.onActivity { it.nativeShare.onEditInFacebook() }
        assertTrue("the share screen stayed", app.waitFor { NativeShareController.current == null })
        assertFalse("the app left", app.isInBackground())
    }

    private fun string(id: Int, vararg args: Any) = app.context.getString(id, *args)

    @Test
    fun toYourStory_opensTheStoryCreatorInTheLayer() {
        share("ShareToStory", photo("story.png"))
        assertOpens(ShareTarget.STORY, inLayer = true, path = "/stories/create")
    }

    // After Share to story the creator moves in-page to Facebook's stories page (seen on a Galaxy
    // A56, 2026-10-27): once nothing is left to share, the user's own stories open there, the new
    // one included, and Back closes the story screen...
    @Test
    fun facebooksStoriesPage_afterTheLastStory_showsYourStories_andBackClosesIt() {
        share("ShareToStory", photo("story.png"))
        assertOpens(ShareTarget.STORY, inLayer = true, path = "/stories/create")
        // The creator took the photo: nothing is left to share.
        ShareMediaQueue.clear()
        val layer = app.layerWebView()!!
        app.loadPage(STORY_CREATE_URL, STORIES_PAGE, layer)
        app.eval("history.pushState({}, '', '/stories'); 1", layer)
        assertTrue("your story's card on Facebook's stories page was never opened", app.waitFor {
            app.eval("window.__opened || ''", layer) == "\"own\""
        })
        assertTrue("the story screen closed instead of showing your stories", app.layerOpen())
        app.pressBack()
        assertTrue("Back didn't close the story screen", app.waitFor { !app.layerOpen() })
    }

    // ... or closes at once there when there's no story of the user's to show...
    @Test
    fun facebooksStoriesPage_withNoStoryOfYoursOnIt_closesTheStoryScreen() {
        share("ShareToStory", photo("story.png"))
        assertOpens(ShareTarget.STORY, inLayer = true, path = "/stories/create")
        ShareMediaQueue.clear()
        val layer = app.layerWebView()!!
        app.loadPage(STORY_CREATE_URL, PAGE, layer)
        app.eval("history.pushState({}, '', '/stories'); 1", layer)
        assertTrue("the story screen stayed open on Facebook's stories page", app.waitFor(15_000) { !app.layerOpen() })
    }

    // ... and opens the creator again for the next shared file.
    @Test
    fun facebooksStoriesPage_withAnotherFileToShare_opensTheCreatorAgain() {
        share("ShareToStory", photo("one.png"), photo("two.png"))
        assertOpens(ShareTarget.STORY, inLayer = true, path = "/stories/create")
        val layer = app.layerWebView()!!
        app.loadPage(STORY_CREATE_URL, PAGE, layer)
        app.eval("history.pushState({}, '', '/stories'); 1", layer)
        // The test page goes: the creator is loaded anew (it may be a new WebView).
        assertTrue("the creator never opened again for the next file", app.waitFor(20_000) {
            val now = app.layerWebView()
            app.layerOpen() && now != null && decoded(app.url(now)).contains("/stories/create") &&
                app.eval("!!window.__testPage", now) == "false"
        })
    }

    @Test
    fun aVideoToReels_opensTheReelCreatorInTheLayer() {
        share("ShareToReel", video("reel.mp4"), type = "video/mp4")
        assertOpens(ShareTarget.REEL, inLayer = true, path = "/reels/create")
    }

    @Test
    fun toYourGroups_opensTheGroupsPage() {
        share("ShareToGroup", photo("group.png"))
        assertOpens(ShareTarget.GROUP, inLayer = false, path = "/groups")
    }

    @Test
    fun asProfilePicture_opensTheProfile() {
        share("ShareToProfilePicture", photo("profile.png"))
        assertOpens(ShareTarget.PROFILE_PICTURE, inLayer = false, path = "/profile.php")
    }

    // Share to story pressed: the creator goes out of sight and the story goes on posting there, in
    // the background, with "Posting your story" in the notification shade (as the Facebook app does);
    // the notification shows the creator again, Back hides it. Posted, it closes.
    @Test
    fun aStoryPosting_goesOnOutOfSight_withItsNotification_untilItsPosted() {
        val layer = openCreator()
        setPosting(layer, true)
        assertTrue("the creator stayed on screen while the story posts", app.waitFor { !app.layerOpen() })
        assertTrue("the posting notification never showed", app.waitFor { postingNotificationShows() })
        assertTrue("the creator was closed, and the upload with it", app.layerWebView() === layer)

        tapPostingNotification()
        assertTrue("the notification didn't show the creator", app.waitFor { app.layerOpen() })
        app.pressBack()
        assertTrue("Back closed the posting creator instead of hiding it", app.waitFor { !app.layerOpen() })
        assertTrue(app.layerWebView() === layer)

        // Posted: Share no longer busy, and Facebook moves on to its stories page (within the 2 s
        // story_posting.js waits before calling it a failure). In that order: the layer, out of
        // sight, closes on the move, and a WebView gone by then never answers.
        setPosting(layer, false)
        app.eval("history.pushState({}, '', '/stories'); 1", layer)
        assertTrue("the posting notification stayed after the story was posted", app.waitFor { !postingNotificationShows() })
        assertTrue("the creator stayed after the story was posted", app.waitFor { app.layerWebView() == null })

        // On screen: "Your story is posted", whose View opens the user's own stories in the layer.
        val view = string(R.string.posting_view)
        assertTrue("no \"Your story is posted\" with View (PostedStoryEffects)", app.waitFor {
            app.textShown(string(R.string.story_posted)) && app.textShown(view)
        })
        assertTrue(app.tapText(view))
        assertOwnStoriesOpen("View")
    }

    // Several photos shared to Story, the first one posted while the app was away: the creator opens
    // again for the next one, and a tap on "Your story is posted" shows it there, rather than the
    // stories page, which took the files left with it (seen on the emulator, 2026-11-10).
    @Test
    fun aStoryPosted_withMoreToShare_theNotificationShowsTheCreatorForTheNextFile() {
        val layer = openCreator()
        val files = listOf("one.png", "two.png").map { name ->
            SharedFile(app.servedFile(name, ByteArray(8)), name, "image/png")
        }
        ShareMediaQueue.start(ShareTarget.STORY, files)
        ShareMediaQueue.take(ShareTarget.STORY) // the first one, in the creator
        setPosting(layer, true)
        assertTrue(app.waitFor { !app.layerOpen() })
        setPosting(layer, false)
        app.eval("history.pushState({}, '', '/stories'); 1", layer)
        assertTrue("the creator never opened again for the next file", app.waitFor(20_000) {
            app.layerOpen() && app.layerWebView() !== layer
        })
        val creator = app.layerWebView()
        // The notification's tap, with the app showing (onNewIntent, as from the background). Not
        // after Home: its key reaches the launcher a moment later, and on CI it came after this
        // start and sent the app away.
        app.start(Posting.ACTION_VIEW_STORY)
        assertTrue("the notification didn't show the creator", app.waitFor(10_000) { app.layerOpen() })
        // The creator kept (it takes the next file; the real page here, on the network).
        val other = app.waitFor(2_000) { app.layerWebView().let { it != null && it !== creator } }
        assertFalse("the notification replaced the creator holding the next file", other)
        assertTrue("the creator holding the next file isn't showing", app.waitFor(10_000) { app.layerWebView() === creator })
    }

    // The app at a test Home, a story just posted: whether Home has been reloaded since. Read from
    // the WebView (its title), not from the page: a page reloaded at the same address can leave
    // evaluateJavascript unanswered, and the test then failed with Home reloaded on time (one run in
    // three on the emulator, 2026-11-13); and on the main thread, not the activity's (the app may be away).
    private fun storyPostedOnHome(): () -> Boolean {
        app.start()
        val reloaded = testHome()
        storyPosted()
        return reloaded
    }

    // Home as a test page (its own title); whether it has been reloaded since.
    private fun testHome(): () -> Boolean {
        val testHome = "Test Home"
        app.loadPage("https://m.facebook.com/", PLAIN_PAGE.replace("<body>", "<head><title>$testHome</title></head><body>"), asHistory = true)
        val main = app.mainWebView()
        val reloaded = {
            var title: String? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync { title = main.title }
            title != testHome
        }
        assertFalse("the test page isn't showing", reloaded())
        return reloaded
    }

    private fun storyPosted() = app.onActivity {
        Posting.started(it, Posting.Kind.STORY)
        Posting.ended(it, Posting.Kind.STORY, Posting.Outcome.POSTED, notify = false)
    }

    // A story posted: the feed's stories row gets it some 30 s later, so Home, at its top, is
    // reloaded then (PostedStoryEffects); not before.
    @Test
    fun aStoryPosted_reloadsHomeAtItsTop_aboutHalfAMinuteLater() {
        val reloaded = storyPostedOnHome()
        Thread.sleep(20_000)
        assertFalse("Home reloaded before the stories row could have the story", reloaded())
        assertTrue("Home wasn't reloaded for the stories row", app.waitFor(20_000) { reloaded() })
    }

    // Posted with the app away (the native share screen's Share sends it back to the app the share
    // came from): Home is reloaded for the stories row once the user is back, not while it's away.
    // Until 2026-11-17 it never was (the reload needed the app on screen at 30 s).
    @Test
    fun aStoryPostedWithTheAppAway_reloadsHomeOnceTheUserIsBack() {
        val reloaded = storyPostedOnHome()
        app.pressHome()
        assertTrue("the app didn't go to the background", app.waitFor { app.isInBackground() })
        Thread.sleep(35_000)
        assertFalse("Home reloaded with the app away", reloaded())
        app.start()
        assertTrue("Home wasn't reloaded once the app was back", app.waitFor(15_000) { reloaded() })
    }

    // Posted with the main view elsewhere (the app came back on another page): Home is reloaded for
    // the stories row once the user is there, at its top. Until v1.50.1 it never was: not on Home at
    // the first look, it gave up (the user's report).
    @Test
    fun aStoryPostedWithTheMainViewElsewhere_reloadsHomeOnceTheUserIsThere() {
        app.start()
        app.loadPage("https://m.facebook.com/notifications/", PLAIN_PAGE, asHistory = true)
        storyPosted()
        Thread.sleep(35_000)
        val reloaded = testHome()
        assertTrue("Home wasn't reloaded once the user was there", app.waitFor(30_000) { reloaded() })
    }

    // "Your story is posted" shows once: not again when Android creates the activity again (font
    // size, language, a process kept), as it did for as long as the app ran.
    @Test
    fun aStoryPosted_isSaidOnce_notAgainWhenTheActivityIsCreatedAgain() {
        app.start()
        val said = string(R.string.story_posted)
        app.onActivity {
            Posting.started(it, Posting.Kind.STORY)
            Posting.ended(it, Posting.Kind.STORY, Posting.Outcome.POSTED, notify = false)
        }
        assertTrue("no \"Your story is posted\"", app.waitFor { app.textShown(said) })
        val first = app.activity()
        app.onActivity { it.recreate() }
        assertTrue("the app was never created again", app.waitFor(15_000) { app.activity().let { it != null && it !== first } })
        assertFalse("\"Your story is posted\" said again by the activity created again",
            app.waitFor(5_000) { app.textShown(said) })
    }

    // A tap on "Your story is posted" (its notification): the user's own stories, in the layer.
    @Test
    fun aPostedStorysNotification_opensYourStoriesInTheLayer() {
        app.start()
        app.start(Posting.ACTION_VIEW_STORY)
        assertOwnStoriesOpen("the notification")
    }

    // Facebook's stories page in the layer (logged out here: its login page, the stories page in its address).
    private fun assertOwnStoriesOpen(by: String) = assertTrue("$by didn't open Facebook's stories page in the layer",
        app.waitFor(20_000) { app.layerWebView()?.let { decoded(app.url(it)).contains("/stories") } == true })

    // A feed post whose photos are still going up after Post (feed_posting.js, in the main view): the
    // app stays in the foreground with "Posting your post" until it's sent; a new page in the main
    // view takes the upload with it and ends that.
    @Test
    fun aFeedPostStillUploading_postsInTheForeground_untilItsSent() {
        app.start()
        // Its own address: the start page is at m.facebook.com/, and a second page there leaves
        // evaluateJavascript unanswered.
        app.loadPage("https://m.facebook.com/?n=1", PLAIN_PAGE)
        assertEquals("feed_posting.js isn't in the main view", "true", app.eval("!!window.__astryxFeedPosting"))
        fun report(state: String) =
            app.eval("window.AstryxPage.postMessage(JSON.stringify({ call: 'feedPosting', state: '$state' })); 1")

        report("posting")
        assertTrue("the posting notification never showed", app.waitFor { postingNotificationShows() })
        val postingText = string(R.string.post_posting)
        assertTrue("no posting bar over the page (PostingBar)", app.waitFor { app.textShown(postingText) })
        report("posted")
        assertTrue("the posting notification stayed after the post was sent", app.waitFor { !postingNotificationShows() })
        assertTrue({ "the app still has a posting after the post was sent (${Posting.current})" }, app.waitFor { Posting.current == null })
        assertTrue("the posting bar stayed after the post was sent", app.waitFor { !app.textShown(postingText) })

        report("posting")
        assertTrue(app.waitFor { postingNotificationShows() })
        app.loadPage("https://m.facebook.com/?n=2", PLAIN_PAGE)
        assertTrue("the posting notification stayed after its page went", app.waitFor { !postingNotificationShows() })
    }

    // A failed upload: Facebook's editor comes back (still the creator), kept out of sight until the
    // notification shows it again, for another try.
    @Test
    fun aStoryThatFailsToPost_isKept_forTheNotificationToShowAgain() {
        val layer = openCreator()
        setPosting(layer, true)
        assertTrue(app.waitFor { !app.layerOpen() && postingNotificationShows() })
        setPosting(layer, false)
        assertTrue("the posting notification stayed after the upload failed", app.waitFor { !postingNotificationShows() })
        // Back is the main view's (a page back, or leaving the app from the feed): the failed story
        // is kept meanwhile.
        app.pressBack()
        Thread.sleep(1000)
        tapPostingNotification()
        assertTrue("the notification didn't show the failed story", app.waitFor { app.layerOpen() })
        assertTrue("the failed story was dropped", app.layerWebView() === layer)
    }

    // The story creator's page preloads all its text-story backgrounds (16 MB): during a story
    // share they're answered empty while the shared files wait (StoryBackgrounds), then load as
    // usual (a text story made there afterwards). Create story on the feed loads them.
    @Test
    fun aStoryShare_skipsTheCreatorsBackgrounds_untilItsFilesAreTaken() {
        share("ShareToStory", photo("story.png"))
        assertOpens(ShareTarget.STORY, inLayer = true, path = "/stories/create")
        val layer = app.layerWebView()!!
        assertEquals("a background was loaded during the story share", 204, app.clientAnswer(layer, BACKGROUND)?.statusCode)
        assertEquals("other pictures were answered empty", null, app.clientAnswer(layer, PHOTO))
        ShareMediaQueue.clear()
        assertEquals("a background stayed empty once the files were taken", null, app.clientAnswer(layer, BACKGROUND))
    }

    @Test
    fun createStory_loadsTheCreatorsBackgrounds() {
        app.start()
        // As scripts.js's Create story does; asked again until the page (still loading) takes it.
        assertTrue("Create story never opened the creator", app.waitFor(20_000) {
            app.eval("window.AstryxPage && window.AstryxPage.postMessage(JSON.stringify({ call: 'layerUrl', url: '$STORY_CREATE_URL' })); 1")
            Thread.sleep(500)
            app.layerWebView() != null
        })
        assertEquals(null, app.clientAnswer(app.layerWebView()!!, BACKGROUND))
    }
}
