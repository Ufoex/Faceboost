## Faceboost (Ufoex fork, formerly Materialbook) - v1.2.0

<ins>**Changelog:**</ins>

* Feature: Merged the improvements of the AstryxBook, dh6k, BraveBook and LiteBook forks (see FORK_CHANGES.md).
* Feature: "Desktop orientation" setting (shown with the Desktop layout on): choose portrait (default), landscape or automatic (follows the device rotation), so a tablet can be used lying down. Experimental, it may cause errors.
* Feature: The reel icon layout is saved separately for portrait and landscape, so each orientation keeps its own grid (your current layout stays as the portrait one).
* Feature: Auto-scroll reels (setting): goes to the next reel when the current one ends; a button in the reel viewer pauses it.
* Feature: Reel audio with the screen off (setting, off by default): adds an audio button to the reel viewer that keeps the reel playing when the screen turns off.
* Feature: Check for updates on start (setting, on by default) and a Check now button in Settings; the dialog downloads the new APK and opens the system installer (Android asks once to allow installing from Faceboost).
* Fix: Reels no longer jump to another reel when Facebook rebuilds the list; the thumbnail fades out only when a video starts, not when it resumes.
* Fix: The text typed in the post box (groups and others) is visible in Facebook's dark mode instead of black on black.
* Feature: The app opens more Facebook links: web/mobile/touch/mbasic.facebook.com, fb.com, fb.me and the Facebook app's fb:// and facebook:// links (profile, page, group, event, reel, marketplace...).
* Feature: App renamed to Faceboost with a new icon (the applicationId stays `com.ufoex.materialbook`, so updates keep replacing the installed app).
* Feature: Long-press the app icon for shortcuts: Messages, Search, Marketplace, Reels and Notifications. A link opened from outside (a shortcut) now closes the Messages layer and loads again even if it is the same link twice.
* Feature: Notifications permission is asked the first time the app opens (Android 13+), with a Notifications row in Settings that shows the state and opens the system notification settings.
* Feature: Hide navigation bar (setting): hides the on-screen buttons or the gesture line, keeping the status bar; swipe from the bottom edge to show it.
* Feature: Settings translated to every language of the app (Arabic, Bengali, German, Spanish, French, Italian, Hebrew, Polish, Portuguese, Traditional Chinese).
* Fix: Fullscreen video rotates by the sensor even when the system auto-rotate is off, instead of going back to portrait.
* Feature: The update dialog shows the release notes (headings, bullets, bold) in a card and a progress bar while it downloads.
* Feature: After Android closes the app in the background, it comes back to the page you were on instead of the Facebook home.
* Feature: Keep the app in memory (Settings): opens the battery-optimization exemption so Android is less likely to close the app in the background.
* Feature: Share to the app: links, text, pictures and videos from other apps. A dialog offers Messages (in this app, typed into the chat you pick), the Messenger app, or posting the link on Facebook. Facebook's "Send as message" uses it too instead of jumping to the Messenger app. Your latest chats are also offered as contacts in Android's share sheet (not shown by every system share menu).
* Feature: Facebook notifications (setting, off by default): about every 15 minutes, even with the app closed, it checks the counts on Facebook's tab bar and notifies of new messages, notifications and friend requests.
* Fix: Facebook resets the page to its Home after the app has been in the background for a few minutes (its connection is lost when Android freezes the page); the app now takes you back to the page you were on.
* Tweak: Messenger settings: "Messages in desktop mode" became **Use an external Messenger app** (off by default = Messages opens inside the app). Turning it on shows a Messenger app row with a list of the installed compatible apps (instead of typing a package name).
* Tweak: Sharing to the app no longer asks where to send: it goes to the in-app Messages (you pick the chat) or, with the external option on, straight to the chosen Messenger app. The "Post on Facebook" choice was removed.
* Tweak: The repository is now Ufoex/Faceboost; the app checks it for updates and scripts, and the APK of each release is named Faceboost-<version>.apk. Signing keys (*.jks) are git-ignored.
* Feature: Reel gestures (setting, under Reel controls): hold the video to play it faster (1.5x to 4x) instead of Facebook's copy-link, and double tap the left or right side to go back or forward 5, 10, 15 or 30 seconds, with a small overlay showing it.
* Feature: Resize videos (setting, under Reel controls, off by default): shows the whole video without cropping, with a button in the reel viewer to switch it off temporarily.
* Feature: The reel viewer buttons show the option you just toggled in the middle of the screen (hide icons, fit, auto-scroll, audio) and bounce when pressed.
* Tweak: Hiding the reel icons fades them out and slides the reels over the top bar instead of cutting; showing them again fades them back without moving the layout.
* Fix: The fullscreen button of the extra seek bar now lets you rotate the phone (it asks for fullscreen on the video's container like Facebook's own button).
* Fix: The reel interface no longer flashes back while the icons are hidden.
* Feature: Open web links in a Custom Tab (setting, off by default): links to other sites open in your browser's tab over the app, with the browser's own login instead of Facebook's.
* Feature: Keep screen on (setting): off, while a video plays, or always while the app is open.
* Feature: Export and import settings as a small JSON file through the system file picker.
* Feature: Text size (setting, 85% to 150%) for the feed and the Messages layer, applied right away.
* Feature: The Messages layer follows the phone's rotation (chat list beside the conversation in landscape), and videos in it can use Picture-in-Picture.
* Tweak: Security hardening: backups no longer carry the Facebook session, third-party cookies are off in the Messages layer, the WebView pins file access, Safe Browsing and geolocation, and downloads only accept photos and videos from Facebook pages and Facebook's hosts.
* Tweak: Links that leave the app: web, email and phone open directly, other apps' links ask first, javascript:/file:/content:/data: are refused and intent:// links only follow their web fallback. Links sent to the app must be Facebook pages. Tracking parameters (fbclid, utm_*, __tn__, mibextid...) are removed without touching ref, set or source.
* Feature: Messenger voice and video calls in the Messages layer. The app asks for the camera and microphone when a call starts (only Facebook's own pages can use them) and, if you said no, a window sends you to the app's settings to turn them on.
* Feature: Back on the feed sends the app to the background instead of closing it, so coming back keeps the page.
* Feature: Settings rows to allow opening Facebook links in this app (Android 12+), share the page you are on as a clean link, and log out of Facebook on this phone.
* Feature: App lock (Settings, off by default): asks for your fingerprint, face or phone PIN when the app opens and after more than 15 seconds in the background.
* Feature: The Messages layer has a close button where the Facebook logo was, styled like the header's other buttons (it follows the light, dark and OLED themes). Closing it, or going home from the layer, no longer reloads the feed.
* Feature: Turning the app lock on first asks for your fingerprint, face or PIN to confirm it is you.
* Feature: "Share via..." row in Facebook's share sheet, under Copy link: it copies the post's link and hands it to Android's share sheet.
* Feature: "Copy without mention" row in a comment's options (hold the comment), under Copy: it shows when the comment starts with mentions (the blue names) and copies its text without them. It works from the comment's own text, so it may not be perfect on every comment.
* Fix: The "Share via..." and "Copy without mention" labels follow the language Facebook is shown in, not the phone's.
* Fix: Going back from a reel's comments leaves you on the same reel instead of jumping to the first one.
* Fix: Opening Reels from the tab starts at the first reel instead of where you left off (which could be the end, still loading, a black screen). A reel opened from a card or a link still opens on that reel.
* Fix: Downloading a reel no longer moves the viewer to the next reel (the download's seek to the end counted as the reel ending with auto-scroll on), and the video saved is the one on screen, not a neighbouring reel's.
* Tweak: The download button presses like the other reel buttons and pulses until the file is saved, with its arrow staying centred in the circle.
* Tweak: Downloaded videos are now saved in Movies/Faceboost (was Movies/Materialbook); the files already saved stay in the old folder.
* Feature: Use only built-in scripts (Settings, off by default): never downloads page scripts, only the copies inside the app run.
* Tweak: Releases are now numbered 1.2.x.
* Feature: A Settings gear in the reel viewer, and the gear in the Messages layer header now opens Settings.
* Tweak: Saved downloads are named Facebook_<date>_<time>.
* Tweak: The page can only reach the app's Settings, theme, video state, clipboard, reel audio and Messages calls from the main frame of Facebook or Messenger, not from ads or embeds.
* Tweak: LICENSE updated from upstream.
* Tweak: Settings dialog status bar icons follow its background.
* Tweak: New applicationId `com.ufoex.materialbook`; runtime scripts are fetched from this repo.
* Feature: Opening a reel from the feed now opens out from the card you tapped instead of replacing the feed at once; without a card (link, Reels tab) the viewer fades in.
* Fix: The reel's cover no longer cuts to the video: the video fades in from its first frame, with no single frame of video before the fade. The reel you return to no longer keeps a frozen still over its video.
* Feature: With the icons hidden only the eye stays; the download button now has the same press and tap animation as the others.
* Feature: Leaving a reel (Back) closes it into the card it opened from while it fades out; opening fades in as it grows and now waits for the viewer to be drawn, so a slow load no longer skips the animation.
* Tweak: The playback bar has the same translucent black as the caption bar, without the gradient.
* Fix: Liking a reel while the playback bar is shown no longer drops the like button and the other icons to their original place.
* Feature: Normal videos in the feed open and close with the same animation as the reels (growing from the video, shrinking back into it on Back, with a fade).
* Fix: The download button no longer slides from the corner to its place when a video opens, and the app's buttons fade out with the closing animation instead of showing over the page.
* Fix: Hide groups works again: the mobile site no longer renders a link to the group, so group posts are told by their avatar. Suggested posts with a middle dot (·) separator are hidden too.
* Fix: Settings closed with Back (not the Apply button) applies a changed page setting; the page reloads with it.
* Fix: Turning Desktop layout off no longer leaves the app on the desktop site (a cached redirect from m.facebook.com).
* Fix: Back is no longer ignored while a page is still loading or busy: without an answer from the page in 1.5 s it steps back.
* Fix: A share taken once is not taken again when Android recreates the app (font size or language change, process killed, opened from Recents).
* Fix: No crash when the PiP window closes while the page reports the video state.
* Tweak: The notification check follows redirects by hand and sends the Facebook login's cookies only to https pages of facebook.com.
* Tweak: tools/canary.mjs: a live check of the app on the phone against today's Facebook (feed, group and suggested posts, reel viewer), run by hand before a release.
* Feature: The last feed is shown while the real one loads at the next start (a picture kept in the app's private cache, with a loading bar and spinner): Facebook draws the first posts ~4 s after the page opens, and the picture fills that wait. Not with App lock on, the desktop layout or a link start; deleted on logging out.
* Feature: The video you were watching in the feed goes on in the viewer from the same point, and its frame flies from the feed into the viewer instead of the screen going blank.
* Fix: A reels card opens the reel you tapped, not the last one you had watched on a previous visit (Facebook keeps the list and its position).
* Fix: Swiping down while the reel list was still short no longer carries the viewer to the end of the list (a spinner that never loaded more): the empty loading row at the end is no longer kept in place.
* Fix: The closing animation also runs when Facebook has already removed the viewer by the time Back is noticed.

---

## Materialbook - v1.0.0

<ins>**Changelog:**</ins>

* Feature: Add 'Material You' setting that themes Facebook's blues using your MY colors.
* Feature: Hide more login screen distractions.
* Tweak: Settings are now a full page, with visual sections of settings. (upstream)
* Tweak: Settings use Material You fallback colors on Android 10 or below.
* Tweak: Change the button at the bottom of settings to a 'Support my work! ☕' button.
* Tweak: Change settings gear's icon and color.
* Tweak: Change default settings.
* Tweak: Make loading bar's background transparent.
* Tweak: Increase settings header vertical padding
* Tweak: Make settings header use default background color
* Fix: Navigation bar's color follows the settings' background color when inside settings.
* Fix: Improve AMOLED Black.
* Non-app related: Improved the README.

> [!NOTE]
> I'm sorry this update has taken multiple months.
>
> The Material You script was not good enough to publish by my standards
> (even when it did get the job done), so as I got better I did a full rewrite
> and made it 4x shorter and increased the coverage.

> [!TIP]
> Did you find a place that isn't AMOLED Black or Material You? Comment
> in [this discussion](https://github.com/eepiemi/Materialbook/discussions/1).
>
> Or maybe you're dissatisfied with the lack of translations for some elements? Help
> me get everything translated by commenting in
> [this discussion](https://github.com/eepiemi/Materialbook/discussions/2).
> Any help with the large amount of gaps that are present will be HIGHLY APPRECIATED!!
>
> Or you just have an issue? File an issue [here](https://github.com/eepiemi/Materialbook/issues/new/choose).
> I can't guarantee I'll be able to fix it with my current Kotlin + Jetpack Compose skills though 😅

I REALLY hope you enjoy what has become the biggest project of my life! 🥹* Fix: Holding the video no longer leaves the "2x" speed on when you swipe back with the system gesture: touches that start at a screen edge are ignored, and the speed is restored if the touch is cancelled or the reel is left.
* Tweak: The debug build is named "Faceboost Debug" in every language.
* Tweak: Page scripts are never downloaded any more: the app always runs the copies bundled inside it, so a script change reaches you with the app update. The "Use only built-in scripts" setting is gone.
* Tweak: The settings gear is removed from the reel and video viewer (Settings stays in the top bar), and the hide-icons (eye) button is now the last one in the column of reel buttons.
* Feature: The update dialog shows the release notes in Spanish or English (other languages get English), from the language blocks of the GitHub release.
* Feature: Move the reel buttons, the download one included: hold one to enter edit mode (the buttons wiggle, a grid and Save/Cancel appear), drag it to any cell of the grid down to the bottom of the screen (it snaps to the cell, and swaps with the button that was there) and Save to keep the layout.
* Feature: The Desktop layout setting can be switched off on a tablet (before, large screens were locked to desktop). With it off, the app presents a generic phone to Facebook so a tablet gets the phone site, filling the whole width. Phones keep their own user agent. Without a choice, a tablet still starts on desktop.
* Feature: The collapsing toolbar works in desktop mode too: the top bar slides up and fades out when scrolling down and comes back with the same animation when scrolling up.
* Feature: Reel controls in desktop mode: the buttons (fit, auto-scroll, audio, hide icons), the seek bar on paused reels and the screen-off audio now work on the desktop site.
* Feature: Hiding the reel icons on the desktop site hides everything around the video (side rail, header, actions, caption) and enlarges the page so the video fills the screen; the fit button switches between the whole video and covering the screen. Facebook's own scrolling is kept, so the next reel slides in with its picture.
* Fix: With the icons hidden, tapping the video pauses and resumes it (desktop and phone), and the extra bar with time, seek, fullscreen and volume shows while it is paused (it was switched off in hide mode).
* Feature: Old cache is deleted every time the app starts: its own temporary files (update APK, clipboard images, download leftovers) after a day, and the WebView's cache only when a file is two weeks old (Facebook's scripts are reused for weeks).
* Tweak: Tablets stay in portrait while browsing, like phones (only fullscreen video rotates, and the Messages layer follows auto-rotate). Laid flat, Facebook's phone site is cropped and capped at 800 px wide.
* Feature: Settings are grouped into 8 collapsible categories (General, Appearance, Feed, Reels and media, Picture-in-picture, Messages, Privacy and security, Backup and updates), each with an icon and its number of options. The Customize feed dialog is gone: its switches are now inside Feed.
* Feature: Hide AI-generated posts (setting under Feed, off by default): hides the posts Facebook labels as AI content, in English, Spanish and Vietnamese (mobile site only). The idea and the label list come from the tachiyuu/Materialbook fork.
* Tweak: Reel gestures work by thirds of the screen: double tap on the left third goes back, the middle gives a like (a second double tap takes the like back) and the right third goes forward. A thumb up or down, or a rewind or fast-forward icon with the seconds, pops up where your finger was, also with the reel icons hidden. The hold-to-speed indicator shows above your finger.
* Fix: The playback bar of a paused reel no longer covers the Save and Cancel bar while you move the reel buttons.
* Feature: Facebook's own Google Ads pixel (www.fbsbx.com/paid_ads_pixel) is blocked: its hidden frames stay empty and Google's scripts never load.
* Fix: Sponsored reels labelled in non-Latin scripts (Hebrew, Russian, Japanese, Hindi...) are hidden: the label match no longer relies on word boundaries, which only know ASCII letters. Adds the Hebrew label.
* Feature: Facebook's "better on the app" sheet is pressed away by itself, only when it comes up on its own and never right after a tap.
* Fix: Picture-in-Picture stays on the video after a long screen lock (from AstryxBook).
* Fix: Added the ProGuard rule that keeps WorkManager's database constructor, which R8 stripped in release builds (from AstryxBook).
* Feature: A single tap on a reel waits a moment before pausing so a double tap (back, like, forward) never pauses the video first; pausing and resuming show an icon where you tapped, and the playback bar slides in and out.
* Tweak: Lighter page scripts: the feed filters and the PiP detector batch their DOM checks once per frame, which helps slower devices.
* Feature: With the playback bar of a paused reel showing, Facebook's like, comment and share buttons and the author and caption move up above it; the app's own reel buttons (download, hide icons...) no longer sit over Facebook's buttons.
* Tweak: The playback bar of a paused reel is transparent with a thin white line like Facebook's own bar, and it now also shows when a neighbouring reel (off screen) has its own bar; the app's reel buttons move up together as a column when Facebook's buttons rise.
* Fix: With the reel icons hidden, a single tap paused the video at once and played it again 0.3 s later; it now pauses (or resumes) once, after the wait for a possible double tap.
* Fix: The app's playback bar is no longer drawn over Facebook's own seek bar: the detection looked at an invisible accessibility input instead of the bar Facebook draws (.seekbar-active), so both showed. Now it only appears when Facebook shows none.
* Fix: With the reel icons hidden, a paused reel shows the playback bar again (time, full screen, volume) and Facebook's own seek bar is hidden, so there is only one line; a tap on a reel shows a dark circle with a pause or play icon where you tapped.
* Fix: Reels no longer stay on a black screen with a spinner after a sponsored reel is hidden: an ad is not hidden while it is the last reel loaded, the hidden ad no longer pauses the reels that follow it, and an ad hidden while on screen moves to the neighbouring reel.
* Fix: The reel cross-fade also works in reel viewers opened from a /videos/ link, not only /reel/ ones.
* Fix: Hiding ads, suggested posts, people you may know, reels and groups works again now that Home draws each post as separate rows.
* Fix: Only a real connection error replaces the page with the network error dialog.
* Tweak: Material You and AMOLED Black restyle only what changed instead of the whole page on every change.
* Feature: Reels fade by position while you swipe: the reel that leaves goes dark as it moves away and the one that comes in is revealed from dark, with one curve for both so the tone does not jump where they cross.
* Feature: A reel you leave keeps its last video frame, paused and in place (behind its name and caption), until its video plays again, so swiping back never shows it empty. The frame is kept while the list moves and put in the reel when Facebook moves the video to another one.
* Feature: When a reel's video starts from the beginning, its cover fades out over it, placed in the reel so it moves with it and drawn where the video's picture is.
* Feature: With the reel icons hidden the video is centred on the whole screen, not under the hidden header strip.
* Fix: With the icons hidden, the description and icons of the reel that was leaving came back for a moment when you swiped slowly, and the ones of the reel coming in showed up: the neighbouring reels are hidden too and what Facebook adds to a reel is hidden before it is painted.
* Fix: The cover of a reel is no longer shown on top of the video, which made the reel's text show twice, offset, while it slid into place.
* Feature: Merged the December 2026 AstryxBook changes: app lock when the screen turns off, block screenshots, clear the cache on leaving, start on Feeds, text size as a page zoom with optional text wrap, links opened in the app, native share, edit photos of a post, story and reel tools in the Messages layer, a developer options screen and a live check against Facebook. Faceboost's own features (copy without mention, the Faceboost download folder, the loading screen, update checks) are kept.
* Fix: The feed's top bar and the posts no longer leave a gap under the tab bar after Facebook's layout change.
* Fix: A long photo opened from the feed is shown whole the first time, not cut off until you reopen it.
* Fix: The profile picture beside "What's on your mind" no longer stretches across the row on some starts.
* Tweak: The feed asks for the next posts five screens ahead instead of thirty, so it keeps up with a fast scroll without loading hundreds of posts (less CPU and memory).
* Fix: The tab bar (Home, Friends, Messages...) is no longer left behind the top bar as an empty black band when its first tab is called "Feed de inicio" (the match was case sensitive).
* Fix: Facebook's account and login screens in AMOLED black no longer show dark text on black or a white screen (the light variant of those screens is detected and recoloured).
* Feature: The settings button in the reels viewer hides with the other reel buttons when you tap the eye.
* Tweak: After an update the app clears the page cache and Facebook's screen width cookie once, so pages are not laid out wider than the screen (like zoomed in) because of a value left from before. You stay logged in.
* Tweak: The bug report form asks for a screenshot of the installed version.
