# AniBox help for the TV and phone app (English). de.md has the same topics, groups and screens.
# "# group id | Name"; "## topic-id | Title" then "group:", "screens:" (home, library, show, review,
# settings, player, channels, setup), "only: tv|phone" (left out = both), "words:" and "see:" lines;
# "> one-line answer"; numbered steps; "- good to know"; "### Heading" starts
# a part with its own steps and notes. "[tv]" or "[phone]" at the start of a step or
# a note keeps it to that device. "-> home|library|review|settings" at the end adds a "Take me there"
# button. **bold** = a button or page name as the app shows it. "## news:<version> | Title" lists
# what's new in that version. Examples use made-up names and addresses only.

# group start | Start here
# group watching | Watching
# group channels | Channels
# group away | Away from home
# group shield | The Shield
# group lists | Lists and Plex
# group fix | Fix things

## start | Getting started
group: start
screens: home, setup
words: begin first new install setup connect sync folder qr code pc welcome
> Your Sync folder is made by itself on this device. Then link it with your other AniBox devices, or read the drives plugged in here.
1. Open AniBox. The Sync folder is ready in this device's own storage; you choose nothing for it. You can move it later: **Settings → Devices and link → Sync folder → Change…** -> settings
2. Link with your PC or other devices: on the same Wi-Fi they show up as **Link with …** (both screens show the same 6 digits), or type a device's 6-digit code. -> settings
3. [tv] Drives plugged into this Shield: **Use this device's own drives** → tick the folders that are libraries, or **Pick from a folder…** to open the folder that holds them and tick several at once → **Save** → **Scan now**.
4. Your shows appear on **Home** and in **Library**. -> home
- [tv] The first time, Android asks for **All files access** for AniBox. Without it the drives can't be read.
- Nothing is read until you press **Scan now**, and nothing is ticked for you.
- [tv] With the remote: **Left** opens the side menu from anywhere, **Right** goes back to where you were. On **Home**, **Back** goes to the menu first; a second Back closes AniBox.
- Older AniBox on the PC (before 1.82)? It still needs a shared Sync folder: **Scan the QR code**, **Paste the code's text** or **Type it in**, then the share's user name and password once.
- The password stays on this device, sealed with a key only this device has. It never goes into the Sync folder.
see: sync, homebase, away, link

## settings | Find your way around Settings
group: start
screens: settings
words: settings options preferences groups find search tools advanced
> Settings has the same 8 groups as AniBox on the PC, in the same order, plus Tools and fixes.
1. [phone] **Settings** opens on a short status (Library, Sync folder, Link, Update), **Find a setting** and the groups. Tap a group to open its page; Back returns. -> settings
1. [tv] **Settings** shows the groups on the left. Move up and down to pick one; Right goes into its page, Left comes back. -> settings
2. **Library**: the Sync folder and Sync now, and the library on this device. **Locks**: a lock per library.
3. **Watching**: profiles, the player (**Skip time**, **Even loudness**), languages and subtitles (with Subtitle look), skipping and spoiler-free mode.
4. **Devices and link**: this device's name, Link a phone or PC, your linked devices, Sharing and **Advanced** (key keeper, max devices, meeting point, addresses, Forget share passwords).
5. **TV**: your channels in Plex, subtitles in the picture and movie night (only where they work). **Show info**: pictures, info files (NFO) and Where to watch.
6. **Accounts and Plex**: MyAnimeList, AniList, Plex and subtitle sites. **AniBox**: the look, **Show newer and advanced settings**, updates and About.
7. **Tools and fixes**: Check my setup, First test, **Device tests**, **Full test**, Something not working?, **Share reports with my devices**, History of changes and Reset to clean install.
- A group with nothing for this device is left out (on a phone there is no TV group, for example).
- Each part of a page is a closed row with a short line of what's inside: tap it (or press OK) to open or close it. AniBox remembers which ones you left open.
- With a large font or display size (or long German words), labels and titles keep their words whole: a label gets a little smaller instead, and in German a long word splits at a syllable with a hyphen.
see: start, checksetup

## link | Link your phone, Shield and PC
group: start
screens: setup, settings
words: link pair pairing connect code qr wifi find shield pc phone folder pick drive
> AniBox on the Shield, your phones and the PC find each other on your Wi-Fi while they're open.
1. On the device that already has the library: **Settings → Devices and link → Link a phone or PC** shows a QR code, its name, address and a 6-digit code.
2. [phone] In the setup, tap **Use the library from …** under "Found on your Wi-Fi", scan the QR code or type the code. A device without a library shows **Link with …**: that only links the two.
2. [tv] In the setup, choose **Use this device's own drives**, or **Pick the folder** to choose the drive and folder with the remote.
3. [phone] Only the share's password is asked, once. Wrong folder? **Pick the folder** lists the share's folders.
- One tap: on the same network, tap **Link with …** next to a device. It asks there **Link with …?** with 6 digits; press **Accept** on that screen when both show the same digits. Older versions still need their code.
- Not on the same network? **Settings → Devices and link → Advanced → Link from anywhere**: **Show a code for 10 minutes** on one device, type its 12-character code on the other, on any network. It's off until you press it and works once. Both on mobile data or behind strict routers? Link once at home instead.
- **Settings → Devices and link**: **Rename** changes what your other devices call this one. **When another device asks to link**: **Ask me** or **Always accept**. Always accept works only at home (a network you marked, known by its router) and only for devices on it; **Accept everywhere for 10 min** drops that for 10 minutes (also strangers on a hotel or café Wi-Fi). Two devices that both have linked devices of their own don't link with each other: **Leave the link** on one first.
- **Settings → Devices and link → Advanced → Leave the link**: **Tell my linked devices to forget this one** (ticked) gives them a new link key without this device, so it can't come back by itself. A device that keeps the keys hands that role over first. Linked again after a reinstall? The old entry with the same name doesn't count toward **Max linked devices**; remove it with **Old …? Remove it**.
- **This device keeps the keys**: only the key keeper can hand out a new link key or remove a device. Turning it on asks first: the key keeper, or with none yet the PC that joined first, then the Shield, then the phone the others joined, gets **Accept / Decline** with 6 digits that both screens show. That device itself becomes keeper at once.
- Key keeper gone for good (uninstalled, broken)? Once it hasn't been connected for 7 days, **Settings → Devices and link → Advanced → Stop using … as key keeper** asks your other devices; each accepts on its own screen with 6 digits. Then the old keeper is removed and no device keeps the keys. A linked device not connected for 30 days shows **Not seen since … Remove it?**; nothing is removed by itself.
- **Settings → Devices and link → Advanced → Max linked devices**: the most devices your link may have (no limit at first). When it's full, new devices can't link; devices already linked always stay. The key keeper sets it; without one the PC that joined first, then the Shield, then the phone the others joined.
- Already set up? **Settings → Devices and link → Link a phone or PC → Link with another device**: type the other screen's code. No library is needed on either device. During the setup, **Link a phone or PC** shows this device's own code for the others.
- **Settings → Devices and link → Link automatically → Link devices on my Plex account**: sign into Plex once on each device (this adds "AniBox Link" under Plex → Authorized Devices). Devices signed into the same Plex account then link by themselves on the same Wi-Fi, with a notice. Only the account's owner counts, not Plex Home members or managed users. A device taken off Authorized Devices shows **Remove it?**; nothing is removed by itself.
- **Your AniBoxes on Tailscale**: the PC finds this device on your Tailscale network by itself (from anywhere) and links it with one tap. On this device, **Settings → Devices and link → Link automatically → Find my devices through Tailscale → Add a Tailscale key** (a read-only key: Tailscale admin page → Settings → Trust credentials → Credential → OAuth, Devices → Core: Read only) lets it find them itself. Paste it on the phone; the Shield doesn't need one. Devices shared in from someone else's Tailscale network are left out.
- **Other ways to link** (in Link a phone or PC): typing another device's code, for one that isn't on your Wi-Fi or Tailscale network, or an older AniBox.
- **My Tailscale network counts as home**: Always accept also takes a device that asks over Tailscale. A phone or Shield can't tell a device someone shared with you apart, so turn it on only if you haven't accepted shared devices.
- The QR code and the code say where the library is, never a password.
- A linked device that's off or away is looked for every 30 seconds; opening AniBox or changing the network looks again at once.
- Don't want to be seen? Turn off **Show this device to your other devices** in **Settings → Devices and link**.
- Since 0.60: one field takes a 6-digit or 12-character code, and key keeper, Max linked devices, Always accept and the Tailscale key sit under **Advanced linking** (it opens by itself when one of them is set). **Check linking** tests the link and names the one thing to fix; on a phone it offers the **Battery** settings, because battery saving can stop the link in the background.
- A device you **Remove** (or that you leave) stays removed, also when it is signed into the same Plex account. Linking it again by hand or by code takes it back.
- Two devices on different AniBox Link versions: **Check linking** says which one is older ("This device runs an older AniBox, update it" or "<name> runs an older AniBox").
see: start, addresses

## friends | Share with friends
group: start
screens: settings
words: share friend guest invite code accept remove shared with me watch together lend
> Share this device with ONE friend's device, without linking it to your other devices: **Settings → Devices and link → Share with friends**.
1. **Share this device…**: tick the libraries your friend may see, then **Make a code**. It works for 10 minutes and for one device. Send it to your friend. -> settings
2. Your friend types the code (or scans it) under **Shared with me** in their AniBox, on any network.
3. Their device shows up here as "wants to join": press **Accept**. Nothing is given out before that.
- They see only the libraries you ticked: no other devices, no settings, none of your watched marks. Their own watched marks stay on their device.
- **Change** picks other libraries, **Remove** stops it at once. Your own link isn't touched.
- What friends share with you: **Open** shows their shows and plays them; playing needs their device on. **Remove** takes it off this device.
- The code is the proof, like Link from anywhere: send it only to the friend you mean.
- Since 0.60: a share can end after 7, 30 or 90 days (or never), each row shows when the friend last connected, a share works only on the device that took the code, and shares rest while AniBox Link is off. A code made with 0.59 must be made again.
see: link

## sharing | Who sees and plays each library
group: start
screens: settings, show
words: share shared with only this device my devices friends plays from drive password files sharing hide
> Each library of this device picks who sees it: **Settings → Library → Shared with**.
1. **Only this device**: your other devices don't list it and don't play it. -> settings
2. **My devices**: your linked devices list it and play it, from the drive when they know its password, else through AniBox on this device while it runs.
3. **My devices + friends**: the same, and you can also offer it under **Share with friends**.
- Your libraries from before 0.68 start at **My devices**, so nothing disappears. A library you add later starts at **Only this device**.
- A show's page says where it plays from: **Plays from the SHIELD drive**, **Plays from PATSCHGO-PC (AniBox open there)**, or why it can't play here.
- **Settings → Devices and link → Sharing** sums up what this device gives out. Single folders outside a library stay under **Advanced** there.
- The drive password of the Shield opens its drives for any device that has it, whatever you pick here. Keep it only on devices you trust.
- **Only this device** shows are hidden on your other devices, but their names are still in the Sync folder's library list. A PC or app older than this version says "update the app" for such a list: update this app together with or before the PC.
see: link, friends

## sync | How this device and the PC stay in step
group: start
screens: home, settings
words: sync synced pc progress watched journal newest library json update offline
> The PC writes the library into the sync folder; this device writes what you watch next to it.
1. **Sync now** on Home or in **Settings → Library → Sync folder** reads the newest library. -> settings
2. What you watch here is written into the sync folder; the PC reads it the next time it runs.
- The newest place wins on every device. Syncing never marks an episode as not watched; only you do that, by hand.
- "Not synced": the library from the last sync is still shown, and what you watch is kept and sent later.
- "Update the app": the PC's AniBox is newer than this app. See Updates.
- Matches, locks and approvals you make here also go to the PC.
- An episode you un-marked by hand stays un-marked: an older watched line from another device or copy doesn't mark it again; only finishing it again does.
- A library list on the share that is empty is never taken over one with shows; a much smaller one waits a day first.
see: start, review, updates

## homebase | Let the Shield keep the library
group: shield
screens: settings
only: tv
words: home base shield keep library scan drives without pc libraries match recognise
> The Shield can read its own drives, recognise the shows and write the library for your phones itself.
1. **Settings → Library → Library on this device** → switch on **This device keeps the library**. -> settings
2. **Libraries …**: tick the folders that hold your shows or films, say what each holds, which title language it uses and how folders become shows: **One per folder** (subfolders belong to the show) or **Every video folder** (each folder with videos is its own show).
3. **Save**, then **Scan now**. Later it reads the drives again about once a day while AniBox is open. Libraries deeper inside a drive: **Pick from a folder…** → open the folder that holds them → tick each library → **Add 4 libraries** (or **Add this folder** for the open one).
4. To add a phone: **Settings → Devices and link → Link a phone or PC** shows the code to scan.
- AniBox needs **All files access** to see the videos on the drives. Without it a scan stops and shows **Allow All files access**.
- The first run downloads the anime lists (about 60 MB, then once a week).
- Only show names are looked up online (AniList, Kitsu, Wikidata). Your video files are only read.
- When the PC runs, it still writes the library; shows the Shield found keep their place.
see: review, infofiles, start

## library | Find your way around the Library
group: start
screens: library
words: library search filter sort language dub sub watched kind anime series movies ova documentary home video
> The chips at the top switch between Anime, Series, Movies, Documentaries and Home videos; **Filter** narrows it down.
1. Open **Library**. -> library
2. [tv] **Search** in the menu on the left opens the search box.
2. [phone] Tap the magnifier to search by English or Japanese title.
3. **Filter**: library, type (OVAs, Specials, ONAs …), watched, language (German dub, English subtitles …) and the order.
- **Clear** in the filter sets everything back.
- **Home videos** sort by date, newest first, and are never looked up online. You pick a library's type on the PC (Settings → Library) or, without a PC, when you choose your libraries.
see: show

## surprise | Let AniBox pick a show (Surprise me)
group: start
screens: home, library
words: surprise random pick dice roll reroll re-roll choose decide what to watch shuffle
> The dice at the top of Home and Library picks one show at random from the libraries you choose.
1. [tv] Go up to the top of **Home** or **Library** and choose the dice.
1. [phone] Tap the dice at the top of **Home** or **Library**.
2. Choose one or more libraries, or **All libraries**. Switch on **Include shows I've already watched** if those may come up too.
3. **Pick a show**. Then **Play**, **Show info**, or **Re-roll** for another one.
- Without the switch, shows where every episode is watched stay out; ones you started still come up and Play goes on where you stopped.
- Re-roll doesn't show the same show twice until all the others had their turn. A kids profile only gets its own shows.
see: library, show

## show | A show's page
group: start
screens: show
words: show page episodes resume play from the start mark watched more not on your drives missing tracking more like this similar recommendations
> Everything for one show: play, episodes, your lists and what's missing.
1. **Resume** goes on where you stopped; **From the start** plays the first episode.
2. Pick an episode to play it, or use **More** to mark it as watched or not watched.
3. [phone] **On TV** plays it on a TV on your Wi-Fi (Chromecast, smart TV, CastApp TV, Roku, Apple TV). **Download to this phone** keeps it for offline.
- The TV line says whether the TV plays it as it is, or why not.
- **Not on your drives** lists other seasons, OVAs and films of the show.
- **More like this** at the end lists similar shows, yours first. Switch between **All**, **On my server**, **New to me** and **Server + my services** (the services you ticked in Where to watch).
- **Match and lock** shows the MyAnimeList match and the lock. See Check matches on the Review tab.
see: player, castapp, downloads, review

## player | Watching an episode
group: watching
screens: player
words: player play pause skip opening ending sleep timer next up still watching tracks sound subtitles buttons remote
> The player remembers your place, skips openings and plays the next episode by itself.
1. [tv] OK pauses, Left and Right jump back and forward (10 seconds unless you change **Skip time**), Up or Down shows the buttons, Back closes. **Hold** Left or Right to rewind or fast-forward.
1. [phone] Tap the picture to show the buttons. **Hold** the left or right half of the screen to rewind or fast-forward.
2. **Sound** and **Subtitles** pick the track for this episode. No subtitles in your language? **Subtitles from speech** writes them on this device, offline.
3. **Skip opening** / **Skip ending** shows while they play.
4. **Sleep timer**: after some minutes or at the end of this episode.
- After three episodes in a row AniBox asks **Still watching?**.
- [phone] Leave the app while playing and the video goes on in a small window.
- [phone] On mobile data AniBox asks first: **Play on mobile data**.
- **Play on TV** at the top sends the episode to a TV from where it is.
- **Settings → Watching → Player**: **Skip time** (5 to 60 seconds) and **Even loudness** (quiet voices louder, loud scenes softer).
- **Settings → Watching → Counts as watched at** shows the PC's setting ("80 % · set on <PC>"); without a PC an episode counts at 95 %.
see: langs, skip, subsonline, castapp

## langs | Sound and subtitle languages
group: watching
screens: settings, player
words: audio sound subtitles language dub sub japanese german english track auto always off
> Pick your languages once; AniBox chooses the right sound and subtitles for every episode.
1. **Settings → Watching → Languages and subtitles → Audio languages** and **Subtitle languages**: best first. -> settings
2. **Subtitles**: **Auto** shows subtitles in your languages unless the sound already is that language; **Always** or **Off**.
- None picked = the same as AniBox on the PC.
see: player, subsonline

## skip | Skip openings and endings
group: watching
screens: settings, player
words: skip opening ending intro outro credits op ed preview recap dub tv recording sound
> A **Skip** button shows during openings and endings, or AniBox skips them by itself.
1. **Settings → Watching → Skipping**: **Skip openings by themselves** and **Skip endings by themselves**. -> settings
2. **Find openings and endings by sound** (on by default): when an episode without marks starts, this device compares its sound with the episodes next to it in the same folder and finds the opening and ending they share. The button shows once that's done, usually from the second episode on. Works for dubs and TV recordings.
3. **Play on TV**: the **Playing on TV** bar shows the same **Skip** button, and CastApp 4.12 or newer shows it on its casting card too.
- It uses the openings and endings the PC found (chapters, or the PC's **Find opening and ending**) first, then what this device found.
- Only at home or from this device's own drive, never over mobile data. Nothing goes online. **Find them again** starts over.
- **Skip preview** shows after an ending when the next episode's preview follows it.
see: player, castapp

## subsonline | Subtitles online
group: watching
screens: player, settings
words: subtitles online search jimaku opensubtitles key download missing
> When an episode has no subtitles in your language, the player can look for them online.
1. **Settings → Accounts and Plex → Subtitle sites → Set up on your phone**: scan the code and type your keys on the phone. -> settings
2. While playing: open **Subtitles** → **Find subtitles online …** and pick one.
- Jimaku has Japanese subtitles for anime; OpenSubtitles many languages. Both are free and optional.
- Your keys stay sealed on this device; they don't go to the PC or the sync folder.
see: langs

## profiles | Who's watching and PINs
group: watching
screens: settings
words: profile profiles who family kids pin user
> Each profile has its own progress; profiles come from AniBox on the PC.
1. **Settings → Watching → Profiles**: pick the profile. -> settings
2. **Ask who's watching at start** asks every time AniBox opens.
- A profile with a PIN asks for it. A kids profile only sees its own shows.
- A kids profile has no **Settings** and no **Review**, and no tracking box, title language or Add to collection on a show page. **Your profile → Switch profile** opens Who's watching; a grown-up's PIN is asked as usual.
- Shows the Shield found after the PC's last export follow the kids profile's libraries too. A PIN is checked on this device itself: 6 or more digits are safer.
- Leaving a kids profile asks any grown-up's PIN, every time; 5 wrong PINs mean a minute's wait. AniBox goes back to the kids profile when it starts, when the screen goes off and after 30 minutes nobody used it.
- **Settings → Watching → This device starts as**: a kids profile here shows only that profile at start. Hold OK (or press long) on it to see the grown-ups.
- Bedtime and the daily limit come from the PC and count on every device; a grown-up's PIN gives 30 more minutes. **Your profile → PIN** changes your own PIN on every linked device.
- A kid searching for a show it can't watch yet sees it under **Ask a grown-up**: a grown-up's PIN allows it once or always, or **Send the ask** to a grown-up's phone or PC.
see: sync

## channels | Your channels
group: channels
screens: home, channels
words: channel channels tv live tune guide up down missed repeat new off air break breaks retro back to live
> Make channels in AniBox on the PC; here you tune in and the episode is already running.
1. On **Home**, under **Your channels**, pick a channel. -> home
2. [tv] Channel up and down on the remote switch channels.
2. [phone] Next and previous switch channels.
3. **Missed it?** plays what just ended from the start.
- Breaks, the logo and the retro look you set on the PC play here too.
- Pausing doesn't move the channel: you go on behind it. **Back to live** jumps to where it is now.
- **New** and **Repeat** say whether an episode airs for the first time.
see: plexlive

## plexlive | Your channels in Plex Live TV
group: channels
screens: settings, channels
only: tv
words: plex live tv dvr tuner hdhomerun xmltv guide link 8484 channels not found black picture
> The Shield acts as a TV tuner for Plex, so your channels show up in Plex's Live TV, also away from home.
1. **Settings → TV → Your channels in Plex** → switch on **Show my channels in Plex**. -> settings
2. In Plex Web on the PC: **Settings → Live TV & DVR → Set up Plex DVR**.
3. **Don't see your device?** → type the address the card shows (for example 192.168.1.20:8484) and Connect.
4. As the guide, choose **XMLTV guide** and type the guide address from the card (it ends in /xmltv.xml).
5. Keep the channels ticked, then open **Live TV** in Plex.
- A notification shows while it runs: leave it, AniBox has to keep running for Plex.
- Sound Plex can't take is turned into AAC on the Shield; your files stay as they are.
- No subtitles reach Plex Live TV, and 10-bit H.264 (Hi10P), AV1, VP9, MPEG-2 or XviD videos show a black picture there.
- Two Plex viewers at once; a third gets "no tuner available".
see: plextrouble, channels, burnin

## plextrouble | Plex Live TV doesn't work
group: fix
screens: settings
only: tv
words: plex live tv tuner not found doesn't work black no picture no sound guide empty 503 busy test
> Test the tuner on the Shield first: it checks everything without Plex.
1. **Settings → TV → Your channels in Plex → Test the tuner** (about 10 seconds). -> settings
2. "The tuner doesn't answer": switch **Show my channels in Plex** off and on again.
3. "No channels yet": make a channel in AniBox on the PC, then **Write now** in its settings (**Settings → Devices and link**).
4. "Both tuners are in use": Plex is watching or recording; test again later.
5. Still stuck: **What happened last** on the card says what Plex asked for. Then **Settings → Tools and fixes → Something not working? → Send debug info**.
- Plex doesn't find the Shield: type its address with :8484 yourself; Plex's search often misses tuners.
- The guide stays empty: check the guide address ends in /xmltv.xml, then in Plex refresh the guide.
see: plexlive, checksetup

## burnin | Subtitles in Plex Live TV (test)
group: channels
screens: settings
only: tv
words: subtitles burn in burned plex live tv test speed picture
> Plex Live TV drops separate subtitles. This test checks whether the Shield can draw them into the picture fast enough.
1. **Settings → TV → Subtitles in the picture (test) → Start the test**. -> settings
2. Pick a show (styled subtitles are at the top). The test uses its first episode.
3. Read the result: "It keeps up", "Just about" or "It can't keep up". **Watch the sample** shows a minute of it.
- For a real result, play something in Plex on another device while the test runs.
see: plexlive

## castapp | Play on the TV
group: watching
screens: show
words: tv cast castapp play on tv shield television chromecast dlna samsung lg roku apple tv airplay queue
> AniBox sends the episodes to a TV on your Wi-Fi by itself: Chromecast, smart TVs (DLNA), CastApp TV, Roku and Apple TV. CastApp is not needed.
1. Open a show and tap **On TV**, then pick the TV in the list.
2. **Playing on TV** shows over the bottom tabs and in the notification: back, pause/play, forward; tap the bar for the seek bar, previous, next and **Stop**.
3. In the player, the **Play on TV** button at the top sends the episode on from where it is.
- Files a TV can't play are converted on this device on the way (TV recordings get fresh sound). A smart TV that refuses a file gets it converted on the second try.
- Subtitles: Chromecasts, smart TVs and CastApp TV get them as text; Roku and Apple TV get them burned into the picture.
- An Apple TV may show a 4-digit code the first time: type it in AniBox once.
- Roku can't jump: a jump starts the converted stream again from there.
- With CastApp on this device, **Through CastApp** is one more choice in the list.
- What you watch on the TV counts here like any episode.
see: show, convert

## downloads | Downloads for offline
group: away
screens: show
only: phone
words: download offline plane mobile data storage remove
> Keep episodes on the phone to watch without your home network.
1. Open a show and use **Download to this phone** on an episode (best on home Wi-Fi).
2. Downloaded episodes say **On this phone** and play from there first.
3. **Remove the download** frees the space again.
see: away

## away | Watch away from home
group: away
screens: settings, setup
words: away tailscale vpn mobile data outside travel remote address home 100. link anibox link anywhere router port
> Your videos stay on the drives at home. Away from home the phone reaches them through **AniBox Link**, built in: nothing to install, no account.
1. Link this phone with the Shield once (its QR code or 6-digit code). From then on they find each other on any network, encrypted, and nobody else gets an answer. **Settings → Devices and link → Linked devices** shows how each device is reached. -> settings
2. On the Shield, leave **Ask the router to open a port** on. On a FRITZ!Box also tick “Permit independent port sharing” for the Shield once; then your phone reaches it even on strict mobile networks.
- When two devices can't reach each other directly, a third one passes the data along (the Shield does by default).
- Lost a phone? **Remove** it in Settings → Devices and link → Linked devices: your other devices get a new key.
- On mobile data an episode needs about 0.3 to 1.7 GB; downloads at home save data.
- Signed into Plex? When the Shield can't be reached, a show Plex also has plays through Plex as a smaller stream (720p; **Settings → Watching → Away from home: through Plex**).
### Tailscale, another way
1. Install Tailscale on the Shield and on this phone, with the same account.
2. On the Shield, turn on **Subnet routing** for your home network in Tailscale.
3. Turn Tailscale on here before you leave home.
4. Optional: **Settings → Devices and link → Advanced → Addresses of your devices** keeps a **Home address** and a **Tailscale address** for the Shield. -> settings
- The app tries both at once and uses whichever answers: the home one at home, the Tailscale one away.
- Settings says how it's connected: "through your home network" or "through Tailscale".
- For the device test, Tailscale is the way from away: dt7 ("Turn off Wi-Fi, keep Tailscale on") and dt8 (the Shield restarted) come after the Tailscale steps ts1–ts4, and the report says **Route used** for each.
see: downloads, addresses

## addresses | The Shield isn't found
group: fix
screens: settings, setup
words: address ip not found can't find name host share sign in password wrong guest network
> Phones often can't look up the Shield's Windows name. Type its address once.
1. **Settings → Devices and link → Advanced → Addresses of your devices** → the Shield → type its **Home address**, for example 192.168.0.20. -> settings
2. Your router's list of devices shows the address.
3. Asked for a user name and password again? **Sign in again** behind the dots in **Sync folder**.
- [phone] At home use your Wi-Fi (not a guest network). Away from home, see Watch away from home.
see: away, checksetup

## review | Check matches on the Review tab
group: lists
screens: review, show
words: review match matches approve later wrong change myanimelist lock semi locked open ask first
> Make sure each folder is matched to the right MyAnimeList entry. What you decide here goes to the PC.
1. Open **Review**. -> review
2. Pick a pile: **Needs a look**, **Later** or **Approved**.
3. **Approve** if the entry fits the folder, **Later** to come back, or **Change match** to pick another one.
- On a show's page, **Match and lock** sets the lock: **Open** (may change), **Semi-locked** (only adds what's missing) or **Locked** (changes nothing).
- **Ask first**: every change to that show needs a separate yes.
- These change only AniBox's own lists, never your files.
see: show, infofiles

## lists | MyAnimeList, AniList and Plex
group: lists
screens: settings, show
words: myanimelist anilist mal plex sign in tracking count watched marks list
> Sign in on this device, and episodes you finish here count up on your lists.
1. **Settings → Accounts and Plex → Sign in with your phone**: scan the code and sign in on the phone. -> settings
2. Switch on **Count watched episodes on …** for each list.
3. Plex: **Sign in with a code** and type it at plex.tv/link.
4. **Sync watched marks now** marks watched in both AniBox and Plex.
- Progress only counts up and only for shows whose match is sure. Nothing is removed from your lists.
- On a show's page, **Tracking** shows and edits the entry.
- An unsure match shows "Waiting for a sure match — confirm in Review" in Tracking and goes out once you confirm it. -> review
see: review

## infofiles | Info files for Plex from the Shield
group: shield
screens: settings
only: tv
words: info files nfo plex nfo series agent write test show undo
> The Shield can put the info files Plex's "Plex NFO Series" agent reads next to your episodes.
1. **Settings → Show info → Info files (NFO) → Pick a test show**. -> settings
2. Check the preview, then write. Refresh that show in your Plex library with info files and look at it.
3. **It looks right**: now whole libraries can get info files. **Undo the test** takes them back.
- Only approved shows get files; locked shows get nothing. Files the PC wrote are never replaced.
see: review, homebase

## extras | New episodes, what's missing and statistics
group: lists
screens: home, show
words: new episodes airing out missing statistics stats collections streak
> Home shows new episodes that are out, your collections and what you watched.
- **New episodes out**: air dates from AniList for shows you watch.
- Pinned collections from the PC show as rows on Home.
- **What you watched**: episodes, hours and your streak, at the bottom of Home.
- A show's **Not on your drives** lists its other seasons, OVAs and films.
see: show

## where | Where to watch (streaming services)
group: lists
screens: show, library, home, settings
words: where to watch streaming netflix crunchyroll disney prime service country tmdb justwatch plan to watch
> A show's page says which streaming services in your country have it. A button opens the service's app.
1. **Settings → Show info → Where to watch**: switch it on, then **Set up on your phone** and paste your free TMDB key there. -> settings
2. Tick **Your services**. **Only my services** leaves out the rest; **Show rent and buy** adds paid offers.
3. A show's page shows **Where to watch in** your country, and which episodes aren't on your drives. -> library
4. Search in **Library** also lists shows you don't have; open one for **Add to Plan to watch**. -> library
- It starts with the country and services you picked in AniBox on the PC. The TMDB key stays on this device.
- **Now on your services** on Home: something from your Plan to watch or What's missing arrived on one of yours.
- Data from JustWatch, through TMDB.
see: lists, extras

## convert | A video doesn't play
group: fix
screens: player, show, settings
words: doesn't play error black stutter hi10p 10bit codec hardware decoding dts truehd sound convert
> Most problems are the video's format. Try software decoding, or let the PC make a TV copy.
1. **Settings → Watching → Player → Hardware decoding**: switch it off and try the episode again. -> settings
2. [phone] Sound or picture the TV can't play (DTS, TrueHD, 10-bit H.264): play it on the TV from AniBox on the PC instead. It converts the sound while the TV plays and can make a TV copy (**Make copies**).
2. [tv] Still no picture: AniBox on the PC can make a TV copy of the show (**Make copies** on the show's TV section).
- A show page's TV line says what the TV can't play.
see: checksetup, castapp

## checksetup | Check my setup and send debug info
group: fix
screens: settings
words: check setup debug report send problem log help support
> One button checks the sync folder, the sign-ins, the drives, free space and the tuner.
1. **Settings → Tools and fixes → Check my setup → Check now**. -> settings
2. **Copy the report** or **Send the report**: names and addresses in it are replaced.
3. Still stuck: **Settings → Tools and fixes → Something not working? → Send debug info**.
4. [tv] **Get it on your phone** (under Send debug info) shows a QR code. Scan it with your phone (same Wi-Fi), then **Copy all** or **Save as file** and send it.
5. **Settings → Tools and fixes → Device tests**: drives, library, playback, network, online services, memory. **Full test** walks you through every step of the checklist and makes one report.
- No account, no analytics, no crash reports: nothing is sent unless you send it.
- **Device test (10 steps)** (in the Full test card): only dt1–dt10, in one order across the PC, the Shield and the phone, each with its device. A step of another device says "Pick up the Shield: …" and can still be answered here, so one report holds all ten. Opening it pauses this device's automatic updates until dt10 is answered.
see: addresses, plextrouble

## updates | Updates
group: fix
screens: settings
words: update version new install newer about apk
> AniBox looks for a new version on GitHub and installs it through Android.
1. **Settings → AniBox → Updates → Look for an update**. -> settings
2. **Install the update**. Android asks once to allow AniBox to install apps.
3. **Settings → Tools and fixes → Old update files** shows how much space old AniBox and CastApp APKs take (also ones Downloader put in Download) and removes them with **Clean up old updates**. -> settings
- The update is only installed if its checksum and key match the release.
- After the update, AniBox deletes the downloaded file by itself the next time it starts.
- **Install updates by themselves** (on unless you switch it off): every few hours on Wi-Fi or cable AniBox downloads a new version and installs it while you aren't using it. Android 12 and newer asks nothing (only once for the first update after the switch); older Android, like the Shield's, shows **Install** once the next time you open AniBox. -> settings
- A line under that switch says when Android doesn't let AniBox install apps yet (after a fresh install, for example): press **Allow** there once.
- Under the version it says who made AniBox: **Made by patschgo**.
- During the **Device test (10 steps)** nothing installs by itself: the Updates card shows "Test build … — updates paused for the device test" with **Resume updates**. It ends once dt10 is answered. **Look for an update** still works. Each device pauses when its own Device test is opened.
- An automatic download stops when Wi-Fi or cable is gone or the network costs data, and no update installs while Plex watches a channel through AniBox's tuner.
see: sync

## reset | Reset to clean install
group: fix
screens: settings
words: reset clean install fresh start new setup wipe clear storage testing uninstall remove delete
> Before uninstalling: Reset to clean install removes what Android wouldn't (a Sync folder you moved to a drive, the link on your other devices). It also starts AniBox here as if it was just installed. Your videos stay.
1. **Settings → Tools and fixes → Reset to clean install**. Read what goes and what stays. -> settings
2. Linked with other devices? **Tell my linked devices to forget this one** is ticked: they get a new link key without this device.
3. Is your Sync folder on a drive or a shared folder (not in this device's own storage)? You can tick **Remove this device's entries** there, or, when no other device used a copy of it in the last 30 days, **Remove the whole AniBox Sync folder** (only AniBox's own files in it). The files are listed before you say yes. The buttons for Plex, MyAnimeList and AniList open the pages where you take back the access you gave AniBox.
4. Tick **Keep my downloads** if you want them, then **I understand**, then **Reset AniBox**.
5. AniBox closes and opens on the first setup screen. Uninstall it now if you want: nothing of it is left behind.
- This can't be undone. Uninstalling without the reset leaves the link on your other devices (remove this device there) and a Sync folder you moved to a drive.
- Does this device keep the keys of your link? Hand that role to another device first, or the others aren't told.
- AniBox is in no Android backup: a new install always starts clean, without the old Sync folder or settings.
see: updates, link

## news:0.90.1 | No more hanging on the TV
- **Opening shows on the Shield** is smoother. The list of anime titles was prepared several times at once, which filled the memory, and AniBox could stand still for some seconds.

## news:0.90.0 | Away from home it plays again
- **Away from home**, videos play through AniBox Link, also without Tailscale. Before, the library came over, but every video said "Can't play here". -> link
- **Link from anywhere** works when you type the code on the phone or Shield, and so does **Share with friends**. -> link
- **Linking on the same Wi-Fi** also works when a PC has two network addresses.
- Messages no longer ask for the Shield when you don't use one.

## news:0.89.0 | AniBox Link comes back faster
- **Away from home**, your phone reaches the Shield sooner, also after months and when your home internet address changed. The Shield now looks for a missing device every 30 seconds instead of every 15 minutes, with far fewer packets per look. -> link
- **After a restart** the Shield tries again by itself when the link can't start at once. Before, it could stay off until someone opened AniBox.
- **From Wi-Fi to mobile data** and back, your other devices are looked for at once.

## news:0.88.0 | The kids lock without holes
- **Casting stays yours**: when AniBox goes back to the kids profile while your episode plays on the TV, its place and its watched mark are still saved for you. -> profiles
- An episode left open **closes** when the kids profile takes over, so nobody plays it on. Your place is kept.
- **Every wrong PIN** gets into the note for the grown-ups, also at Time's up and when changing a PIN.
- **Updates by themselves**: when Android doesn't let AniBox install apps yet, a line under the switch says so, with an **Allow** button. -> updates
- **Watch away from home** explains AniBox Link first and Tailscale after it, under its own heading. -> away
- A folder counts as **anime** only when at least half of its shows are anime.

## news:0.87.0 | A quieter Shield
- AniBox Link on the Shield only wakes up when there's something to send, and a linked device that's been off for over an hour (a PC that's switched off) is looked for every 15 minutes instead of every minute. Opening AniBox looks again at once. -> link

## news:0.86.1 | One German word for each term
- In German the app now uses one word for each term, as you picked: **Bibliothek** (Library, was Mediathek in places), **Auf dem TV abspielen** (Play on TV), **Werkzeuge und Reparaturen** (Tools and fixes) and **Zuerst fragen** (Ask first). -> settings

## news:0.86.0 | Kids profiles locked tighter
- Leaving a kids profile asks any grown-up's PIN, every time, with a minute's wait after 5 wrong PINs. AniBox goes back to the kids profile at start, when the screen goes off and after 30 minutes without use. -> profiles
- **This device starts as** (Settings → Watching): a Shield or phone just for one kid. -> profiles
- Bedtime and a daily limit per kid, counted on every device, with **+30 min** for a grown-up's PIN. Wrong PINs leave a note for the next grown-up. -> profiles
- **Ask a grown-up** for a show right there with a PIN, or send the ask. A grown-up changes their own PIN under **Your profile → PIN**. -> profiles

## news:0.85.0 | Device test in one go, safer data and kids profiles
- **Device test (10 steps)** (Settings → Tools and fixes → Full test): the ten device-test steps in one order across PC, Shield and phone, each with its device. A step of another device can be answered here too, so one report holds all ten. -> checksetup
- While the Device test runs, this device installs no update by itself (**Settings → AniBox → Updates** says so, with **Resume updates**). It goes on once dt10 is answered. -> updates
- dt7 and dt8 now go through Tailscale, with the Tailscale steps first; the report names the route each episode came by. -> away
- A kids profile has no Settings and no Review on the phone and the Shield; **Your profile → Switch profile** changes to a grown-up. -> profiles
- **Counts as watched at** follows the PC's setting (95 % without a PC). -> player
- MyAnimeList and AniList are only updated for sure matches; an unsure one waits ("Waiting for a sure match — confirm in Review"). -> lists
- An episode you un-marked by hand stays un-marked, and a much smaller or empty library list from the share no longer replaces a good one. -> sync
- **Check linking** says which device runs the older AniBox when two can't talk. -> link
- Errors from subtitle sites, list sites, Plex and the tuner show in your language. -> checksetup

## news:0.84.1 | One size for the bottom bar
- The bottom bar's labels share one size, the largest at which all of them fit on one line, so "Einstellungen" no longer breaks in German or with a larger font. -> settings

## news:0.84.0 | No more words split in the middle
- Discover's season picker shows two seasons per row with their full names and the whole year. -> settings
- In German a word too long for its line splits at a syllable with a hyphen, never anywhere. -> settings

## news:0.83.0 | Updates by themselves
- **Install updates by themselves** (Settings → AniBox → Updates, on by default): AniBox looks for a new version every few hours on Wi-Fi or cable, downloads it and installs it while you aren't using it. -> updates
- On Android 12 and newer Android installs it without a question (the first update after this one may still ask once). On the Shield (Android 11) Android always asks once: the next time you open AniBox, press **Install**. -> updates
- **Install the update** also installs without the extra screen now. AniBox closes for it; a notification says when it's done. -> updates

## news:0.82.0 | Made by patschgo
- **Settings → AniBox → Updates** now says who made AniBox: **Made by patschgo**, in light purple under the version. -> updates

## news:0.81.0 | Skip buttons for every show, also on the TV
- **Find openings and endings by sound** (Settings → Watching → Skipping, on by default): episodes without skip marks, like dubs and TV recordings, get **Skip opening**, **Skip ending** and **Skip preview** once this device has compared them with the episodes next to them. -> skip
- **Play on TV**: the **Playing on TV** bar shows **Skip opening** / **Skip ending** while they play, and the play list sends the times to CastApp 4.12 or newer. -> skip

## news:0.80.1 | Sound on the Chromecast again
- **Play on TV** to a Chromecast: videos that AniBox repackages first (like .ts TV recordings) start with their sound again. The sound now gets up to 15 seconds to be ready instead of 2.5; before, the video started silent when the share was slow. -> castapp
- Stopping Play on TV or switching to another TV no longer closes AniBox.

## news:0.80.0 | Tidier Settings, old updates cleaned up
- Settings pages are made of rows that open and close, like on the PC: tap or press OK to open one. Open ones stay open next time. -> settings
- **Library**: **Scan now** comes first, and each library is one closed row; open it to change who sees it. -> homebase
- AniBox deletes its downloaded update file after the update. **Tools and fixes → Old update files** also removes AniBox and CastApp APKs that are already installed, from Download too. -> updates

## news:0.79.0 | The remote's focus stays where you are
- **Left** goes to the side menu from anywhere on a page, also from Play on Home (it used to jump down to "More in Discover"). **Right** from the menu goes back to where you were. -> start
- Buttons keep the focus after you press them: **Look for an update**, **Install the update**, **Scan now** and the sync button no longer send it to Home. -> updates
- Back from a show page puts the Library back on that show instead of the top, and scrolling up no longer pulls the focus to the first card. -> library
- On Home, **Back** goes to the menu first; a second Back closes AniBox. -> start

## news:0.78.0 | Private libraries stay private
- **Only this device** now also holds against the drive password: a show another device's AniBox found in a folder that this device (or another) keeps to itself is left out everywhere else. Settings → Sharing says what the drive password still opens and how to close it. -> sharing
- **Only this PC** on your PC: a library made private there is taken at once instead of being held back as "a much smaller library", and a PC with every library private no longer counts as empty. -> sync

## news:0.77.0 | Every TV without CastApp, subtitles from speech
- **On TV** now also plays on smart TVs (Samsung, LG, Sony … over DLNA), CastApp TV, Roku and Apple TV, all without CastApp. Files a TV can't play are converted on the way. -> castapp
- **Subtitles from speech** in the player's subtitle list: this device listens to the episode and writes subtitles, offline (the speech model is downloaded once). -> player
- **Share with friends**: a new share ends after 30 days unless you pick otherwise, with a reminder to share only videos you own or may share. -> friends
- **Share reports with my devices** (Tools and fixes, off at first): only then do debug info and test reports, with the show names in them, go into the Sync folder for your other devices. -> settings

## news:0.76.0 | Steadier Play on TV
- Play on TV on a Chromecast keeps going when the Wi-Fi drops for a moment or the TV takes a while: AniBox joins the TV again for up to 2 minutes, keeps the phone and Wi-Fi awake while it sends, and skips an episode the TV refuses instead of closing. -> castapp
- Holding back or forward on a converted episode now jumps once to where you let go, and an episode is no longer skipped when the TV says it ended twice. -> castapp
- The Playing on TV bar stays while the TV is paused for a long time, and goes away when a cast ends before it started. -> castapp
- Holding to rewind or fast-forward ends cleanly when you leave the player, and seek pictures no longer freeze the player when it closes. -> player

## news:0.75.0 | Skip time, hold to rewind and fast-forward
- **Skip time** under Settings → Watching: back and forward jump 5, 10, 15, 30 or 60 seconds, in the player, the Playing on TV bar and the notification. -> player
- [tv] **Hold** Left or Right on the remote (or its rewind and fast-forward keys) to rewind or fast-forward: 2× at first, up to 32× the longer you hold. Let go and it plays on from there. -> player
- [phone] **Hold** the left or right half of the screen to rewind or fast-forward the same way. -> player
- On a Chromecast, holding the Playing on TV bar's back or forward button jumps again and again. -> castapp

## news:0.74.0 | Play on TV without CastApp, seek pictures, even loudness
- **Play on TV** now works without CastApp: AniBox finds Chromecasts (and TVs with Chromecast built in) on your Wi-Fi and plays there by itself, from the phone and from the Shield. Sound that a Chromecast can't play (Dolby, TV recordings) is made fresh, styled subtitles are burned into the picture, your subtitle look and the show's subtitle timing come along, and the TV shows the poster. With CastApp installed you can still pick **Through CastApp**. -> castapp
- The Playing on TV bar and the notification control these casts too. -> castapp
- [phone] Dragging the player's bar shows a **small picture** of that place. Settings → Watching → Seek previews. -> player
- **Even loudness** under Settings → Watching: quiet talk and loud action come out closer together. -> player
- [tv] **Dolby and DTS to the TV or amplifier** under Settings → Watching: the Shield passes the sound on as it is, so your sound system decodes it. -> player

## news:0.73.0 | Control the TV from the phone, cast from the player, file formats
- [phone] **Playing on TV**: while CastApp plays from AniBox, a bar over the bottom tabs shows the episode and the TV, with back 10 s, pause/play and forward 10 s. Tap it for the seek bar, previous, next, stop and Open CastApp. The notification has the same buttons, and its Stop now stops the TV too. Needs CastApp 4.10. -> castapp
- [phone] The player has a **Play on TV** button at the top: the episode goes on on the TV from where it was, and the phone's player closes. -> castapp
- [phone] When the TV goes away (unplugged or switched off), Playing on TV ends instead of waiting 20 minutes. -> castapp
- The player's **info** button (i) also shows the sound (codec, channels, kHz) and the file (type, size); a sound track without a name says its format ("Track 1 · AAC 2.0"). The show page names the file type. -> player
- **Save to Downloads** next to every debug info and test report (Settings, setup, crash, Device tests, Full test, First test, Check my setup): the file goes into Download/AniBox, easy to find in a file app and send. -> checksetup

## news:0.72.0 | Fixes from the check of plans against every device
- [tv] Locks, **Ask first**, matches by hand and Approve you set for the Shield's own shows stay after the next library run (they could fall back once the PC had read them). -> review
- After a library run on the Shield or a phone, the PC's shared episodes still play from the PC (they said "only on the PC" until the PC wrote again). -> sync
- Your reports go to the PC over AniBox Link, so its **Test report from all devices** has them. -> sync
- [phone] **Play on TV**: one skipped or failed episode no longer ends the queue; a failed one is said in a notification. The TV gets this show's sound and subtitle language, and a warning when the PC's check or the file type says the TV may not play it. -> player
- [phone] **Away from home: through Plex** (Settings → Watching): signed in to Plex, an episode plays as Plex's 720p stream on mobile data or when its file can't be reached. -> away
- Only libraries set to **My devices + friends** on their own device can be given to a friend. **Check linking** names a device on another AniBox Link version. **Leave** gives this device a new Share my files key. -> link

## news:0.71.0 | Review no longer freezes, calmer Check linking
- [tv] **Review → Needs a look** no longer freezes and closes AniBox with a big library: the entries a folder could be are now looked up in the background, much faster. -> review
- **Check linking**: the public meeting point counts as reached when it answered in the last 30 minutes (it said "not reached" after one missed visit). A router port or battery optimization are notes marked **!**, not "Fix this first". -> link
- A library set to **Only this device** isn't named in the other devices' list of linked devices.
- A linked device's library with no shows is never taken any more (it emptied your phone's library after PC 1.99.0 sent one). If this device's library is empty, it takes the Shield's back by itself. -> sync
- [tv] The round reload sign no longer gets stuck over the Home banner: on the TV, use the sync button at the top right. -> start

## news:0.70.0 | Clearer Settings on the TV
- [tv] In **Settings** the app's menu on the left shrinks to icons, so there is only one menu. Press left to open it again. -> settings
- Long explanations under a switch show their first sentence; **How this works** opens the rest. -> settings
- The setup's buttons after a crash wrap onto a second line instead of squeezing **Open report**.

## news:0.69.0 | Tidier show pages and Mediathek
- [phone] **Continue watching** is one slim row now. Hold it (or a card in the row below) to mark the episode watched, take the show out of the row, or open it. -> start
- Anime pages have **AniList** and **MyAnimeList** buttons, also pages from Discover.
- **Match and lock** stays folded to one line with the lock's colour; tap it to open. It opens by itself when the match still needs a look.
- **Belongs to it**: other seasons, OVAs and films of the same story as posters, on every anime page. **Whole watch order** opens the full list.
- Tap a **genre** on a show's page to see every show of that genre. -> library
- **Discover**: tap the season's name to jump to any season and year; the posters use the whole width.
- **Mediathek**: **All** shows every kind at once (also documentaries and home videos), a row picks the **device** the files are on, and Watching / Not started / Watched are one tap. The Mediathek remembers your last choice. -> library

## news:0.68.0 | Shared with, per library
- **Settings → Library → Shared with**: each library picks **Only this device**, **My devices** or **My devices + friends**. It decides your other devices' lists and whether this device gives the files out. The Share my files switch is gone. -> settings
- Your libraries from before start at **My devices**, so nothing disappears. A library you add later starts at **Only this device**.
- A show's page says where it plays from: the drive, another device (AniBox open there), your downloads, or why it can't play here.
- **Devices and link → Sharing** says in words what this device gives out. -> settings

## news:0.67.1 | Fixes from your Shield reports
- [tv] Opening **Settings → TV** could freeze the Shield while the app looked at its folders in the background. The settings are now ready before you open a page. -> settings
- The log notes a router that refuses AniBox Link's port once an hour instead of every 5 minutes. -> settings
- [tv] **Continue watching** on the TV home screen works now (Android refused how AniBox asked for its own row).
- **Save as file** on the phone page of a report downloads a real file. If the browser asks, tap **Keep**.
- **Check my setup**, **Device tests** and the **Full test** show a bar with percent, the step and the time left.
- Full test: a linked device that is off or not linked again yet counts as **skipped (not checked)**, not as a problem. -> settings

## news:0.67.0 | Full test
- **Settings → Tools and fixes → Full test**: one step for every item of the home checklist this device can test, each with **Take me there**. -> settings
- **Run automatic checks** runs Check my setup and every device test and answers the steps they cover. Answers you gave by hand stay. -> settings
- **Problem** keeps the last lines of the log with your answer, names and keys taken out. **Send** or **Copy** gives one report with everything, the device tests included. [tv] On a TV, scan the QR code with your phone. -> settings

## news:0.66.0 | Safer link and sharing
- **AniBox Link** now uses standard, well-tested encryption. Update every device and link them again once (shared links with friends too). -> link
- **Remove** a lost device also makes a new Share my files key and says what else to change (drives' password, Plex, Tailscale). -> link
- A linked device's library that is much smaller than this one's is held back until you pick **Take it** or **Keep mine**. The last 3 libraries are kept as copies. -> sync
- Shows of a device that left the link are greyed out. **Hide them** or **Show again** in Settings → AniBox Link. Nothing is deleted. -> link
- **Home networks**: Share my files and the party page answer only on a home network. Tap **This is home**, or **Home for now** for an hour, until tonight or 3 days, and remove old ones from the list. -> settings
- The Plex Live TV tuner only answers Plex on this device, or the address you type under **Plex on another device**. -> plexlive

## news:0.65.0 | Share my files by library
- **Settings → Share my files** now lists this device's libraries, one tick each, with **Share all** and **Share none**. Ticked libraries play on your other devices; unticked ones stay here. A library you add later starts unticked. -> settings
- A phone with no sign-in for the Shield's drive plays a ticked library straight from the Shield, and when the drive doesn't open, the Shield gives the file out instead. -> player
- Single folders moved under **Advanced**, for videos that aren't in any library. A folder inside a library can't be added there: tick the library instead. -> settings

## news:0.64.4 | Your library stays when devices link
- A linked device's newer library (for example an empty one from a PC without folders) no longer takes away the shows this device found on its own drives. They're kept and sent back. -> settings
- A phone with one small library of its own now keeps the Shield's shows too, instead of dropping them at its next scan. -> settings
- When a linked device's Sync folder couldn't be read, AniBox tries again after half a minute instead of five. -> settings

## news:0.64.3 | Continue watching on the TV home screen
- The Shield's home screen refused AniBox's Continue watching row, because AniBox didn't ask Android for the right to write it. It asks now: after the update, your shows appear in the home screen's Play Next row within a few seconds of opening AniBox. AniBox still only changes its own cards there. -> player

## news:0.64.2 | Film check fixed
- 0.64.1 also counted things like a film's soundtrack album as the film, so some films (like the test film "Inception") matched twice and were skipped. Real films come first now. Press **Scan now** once. -> checksetup

## news:0.64.1 | More films found
- Films whose folder name differs only by punctuation ("Bionicle Mask of Light" for "Bionicle: Mask of Light") are found now. So are films with a common name, like "Lincoln (2012)", and a longer title with the same year. Press **Scan now** once. -> checksetup
- The log says when Plex wasn't asked because this device isn't signed in to Plex. -> settings

## news:0.64.0 | Why a film wasn't found, and Plex as a fallback
- Turn on **Show names** in the device tests: the Library test then lists every show and film that wasn't identified, with the reason (for example "add the year to the folder name"). -> checksetup
- Films and series that no site found take their title, year, summary and poster from Plex, when AniBox is signed in to Plex (Settings, Accounts and Plex). AniBox only reads from Plex. -> settings
- Press **Scan now** once to fetch them.

## news:0.63.6 | Film posters one at a time
- Wikipedia refused some film posters when AniBox asked for several at once. They now come one at a time; press **Scan now** to fetch the rest. -> checksetup

## news:0.63.5 | A second way to film posters
- When Wikipedia's page picture is missing, AniBox now takes the poster named in the film's info box. Press **Scan now** once to fetch them. -> checksetup
- **Online services** in the device tests tries the whole film poster way with one well-known film and says where it stops. -> checksetup
- A library named like one of its show folders keeps its name in the device tests. -> checksetup

## news:0.63.4 | Buttons that fit on a phone
- The buttons in the device tests, the crash report and the first test go onto a second line when they don't fit, instead of breaking a word letter by letter. -> checksetup
- The **Drives** test also lists the most common file endings it found, so a missing video type shows up. -> checksetup

## news:0.63.3 | Film posters really come now
- Films found through **Wikidata** got no poster, because Wikipedia leaves film posters out unless asked for them. They are asked for now; press **Scan now** once to fetch them. -> checksetup

## news:0.63.2 | Phone videos and a fairer drive test
- Libraries also find **.3gp**, **.mts** and **.flv** videos (older phone and camera videos). -> checksetup
- The **Drives** device test reads folder by folder level, so one huge folder can't use up its 15 seconds. -> checksetup

## news:0.63.1 | Settings no longer freezes the Shield
- Opening **Settings** checked where the Sync folder is on the screen's own thread, which could freeze a TV with big drives. That check now runs in the background. -> checksetup

## news:0.63.0 | Posters and info without a key
- Shows and films that aren't anime get **posters and info** with no key: a picture already in the show's folder (poster.jpg, folder.jpg, cover.jpg, or Plex's picture next to an episode) comes first, then **TVmaze** for series and **Wikidata + Wikipedia** for films. Only exact titles count, so nothing gets a wrong match. -> checksetup

## news:0.62.1 | Fixes from your first device tests
- **Check linking** no longer shows the port and meeting point as failed while no device is linked yet. -> link
- Reports say **cable** or **Wi-Fi** correctly, name the device that wrote the library, keep the app's name intact, and say "updated" when Android stopped AniBox for an update. -> checksetup
- **Updates** go on where they stopped when the connection drops. -> updates

## news:0.62.0 | Device tests to send
- **Settings → Tools and fixes → Device tests**: Drives, Library, Playback, Network and link, Online services, Memory and speed. **Test everything** makes one report: Copy or Send it, scan the QR code on a TV, and a copy goes into the Sync folder. Addresses and names are taken out. -> checksetup

## news:0.61.3 | Settings no longer freezes with a big library
- **Info files for Plex** checked the drives once for every episode while Settings was drawn, so with a big library the screen froze. It now checks each drive once and works in the background. -> homebase

## news:0.61.2 | Scanning big libraries without freezing
- **Less memory while scanning**: the anime title lists took so much memory that the Shield spent its time clearing it up and the screen froze. They now take a fraction of it, and AniBox may use more of the device's memory. -> homebase
- A scan that ended because AniBox closed isn't started again by itself at the next start: press **Scan now**.
- **Crash alert**: after AniBox crashed or froze, the next start says so. **Open report** shows why, with **Send**, **Copy** and on a TV the QR code for your phone. -> checksetup

## news:0.61.1 | Scans no longer freeze the app
- **No more freezing while scanning**: the screen kept asking the busy drives questions while a scan ran, so Android closed AniBox. Those checks now run in the background. -> homebase
- **Check my setup** and **First test** on a TV: **Get it on your phone** shows a QR code for that report too. -> checksetup
- A clearer "No library yet": it now says whether libraries still need ticking or you only need **Scan now**.
- Debug info lists why AniBox last ended (freeze, crash, out of memory) to help find the cause.

## news:0.61.0 | Pick several libraries at once
- **Pick from a folder…** in the libraries list: open the folder that holds your libraries, tick each one, then **Add**. Each ticked folder becomes its own library. -> homebase

## news:0.60.1 | Fixes from your Shield test
- **Scans find your shows again**: without **All files access** Android showed AniBox the folders but hid the videos, so every library came back empty. The scan now checks first and shows **Allow All files access**. -> homebase
- **Debug info from a TV**: **Settings → Tools and fixes → Get it on your phone** shows a QR code; your phone opens the report to copy or save. -> checksetup
- Home names the device that last changed the library (not always "the PC").
- Setup: coming back from Android's access page carries on with your drives' folders, and **Skip for now** says what skipping means.
- The **Android** folder is no longer offered as a library, and **Use a shared folder (older AniBox)** moved under **Devices and link → Advanced**.

## news:0.60.0 | Safer linking and sharing
- **Simpler linking**: one field takes a 6-digit or 12-character code, **Check linking** tests the link and names the one thing to fix (with a Battery settings button on phones), and key keeper, Max devices, Always accept and Tailscale sit under **Advanced linking**. Setup has a button that goes straight to linking. -> link
- **A device you removed stays removed**, also when it is signed into the same Plex account. -> link
- **Share with friends**: shares can end after 7, 30 or 90 days, show when the friend last connected, work only on the device that took the code, and rest while AniBox Link is off. Make a new share code if you made one with 0.59. -> friends
- **Continue watching skips fillers and recaps** when those settings are on. -> library
- **Home videos**: dates like 12.05.2018 are read, camera numbers are no longer years, and you can set a date by hand. -> library
- Faster and steadier: the app is no longer a debug build, a shared library is kept in memory, router ports left open by a crash are closed at the next start, and updates on TV boxes without the "unknown apps" page open the security settings. -> updates

## news:0.59.0 | Share with friends
- **Share this device with a friend**: a code for one friend's device, only the libraries you tick, and you press Accept. They see none of your other devices or settings, and their watched marks stay theirs. -> friends
- **Shared with me**: type or scan a friend's code, then open and play what they share. -> friends

## news:0.58.0 | Home videos and documentaries
- Two new library types: **Home video** and **Documentary**, with their own chips in the Library and their own rows on Home. -> library
- **Home videos** are never looked up online and sort by date, newest first. Pick the type on the PC, or here when you choose your libraries without a PC. -> library

## news:0.57.0 | Percent while AniBox reads
- **Reading the drives shows a percent**: when this device keeps the library, Settings and Home show the step, the percent and about how long is left. The first run shows no percent while it counts the files; later runs guess from the last one and say "about". -> homebase
- **A big library from the PC** shows how much of it is read on Home while the library is still empty. -> sync

## news:0.56.0 | Find your devices through Tailscale
- **Found through Tailscale**: the PC finds this device on your Tailscale network, at home or away, and links it with one tap. No address, no code. -> link
- **A Tailscale key, if you like**: with a read-only Tailscale key the phone finds your other AniBoxes on Tailscale itself (Settings → Devices and link → Link automatically). -> link
- **The code moved**: typing a code is now under **Other ways to link**, for devices that aren't on your Wi-Fi or Tailscale network. -> link

## news:0.55.0 | Link devices on your Plex account
- **Link devices on my Plex account**: sign into Plex once on each device in Settings → Devices and link → Link automatically. AniBoxes on the same Plex account then link by themselves on the same Wi-Fi. Only the account's owner counts. -> link
- **Proof, not just a name**: each device makes its own key, and Plex lists it under Authorized Devices as "AniBox Link". A device only links when the other proves its key is on your account. Max linked devices and the key keeper still apply. -> link
- **Taken off Plex?** A device linked this way that's no longer under Authorized Devices shows "Remove it?". Nothing is removed by itself. -> link
- **My Tailscale network counts as home**: Always accept also works for devices that ask over Tailscale. -> link

## news:0.54.0 | Uninstall follow-ups: old Sync folder, devices gone, a lost key keeper
- **An old Sync folder on a drive or a share**: Reset to clean install can remove this device's own entries there, or the whole AniBox Sync folder when no other device used a copy of it in the last 30 days. Every file is listed before you say yes. -> reset
- **Move into this device's storage**: Settings → Devices and link → Sync folder offers it when your Sync folder is on a drive or a shared folder. Other devices that still use the old folder keep their copy. -> settings
- **Not seen for 30 days**: a linked device that hasn't been connected for 30 days shows "Not seen since … Remove it?" (an uninstalled phone can't say goodbye). Nothing is removed by itself; you can hide the notice. -> link
- **Stop using a key keeper that is gone for good**: when the key keeper hasn't been connected for 7 days, Settings → Devices and link → Advanced offers to stop using it. Each of your other devices accepts on its own screen with 6 digits; then the old keeper is removed and no device keeps the keys. -> link
- **Take back access**: Reset to clean install has buttons that open the Plex, MyAnimeList and AniList pages where you remove AniBox (only for the ones you signed in to). -> reset

## news:0.53.0 | Clean uninstall and reinstall
- **A new install starts clean**: AniBox is in no Android backup or phone-to-phone transfer any more, so uninstalling and installing again no longer brings back the old Sync folder, settings or link. Data that comes back anyway is wiped at the first start; updating keeps everything. -> reset
- **Reset to clean install before uninstalling**: it can tell your linked devices to forget this one, and remove a Sync folder you moved to a drive. It also gives back the folders you picked for Share my files and clears the TV home screen's Continue watching row. -> reset
- **Leave the link tells the others**: they get a new link key without this device (ticked; a device that keeps the keys hands that over first). -> link
- **A new device's password is asked for**: a share without a saved sign-in is never opened as a guest by itself. -> start
- **Linking again after a reinstall**: the old entry with the same name doesn't count toward Max linked devices, Always accept only works on a device that already has a link, the old entry is removed only once the new device is connected, and a device that has no library yet takes the library id of the one that has. -> link

## news:0.52.1 | Browse to any folder for a library
- **Browse folders…** in the libraries list lets you open a drive and go into its folders with the remote or a finger, then **Add this folder** for the one that holds your shows or movies. Before, only the drives' top folders were offered. -> homebase

## news:0.52.0 | Your own Sync folder, linked devices show their libraries
- **Linked devices show their libraries and Sync folder**: Settings → Devices and link lists each linked device with its libraries ("Anime (812 shows), Movies (40)") and where its Sync folder is. A device that is off shows what it said last ("as of …"). A device that shows "Update AniBox there to see its libraries" runs an older AniBox. -> link
- **Your Sync folder is made by itself on every device**, in its own storage: no more choosing a folder during the setup. Linked devices swap their library and progress over AniBox Link. **Settings → Devices and link → Sync folder → Change…** moves it: every file is copied, checked, and only then are the old copies deleted. Older devices keep using a shared folder as before. -> settings
- **Put two links together**: when both devices are linked with others already, tap **Put the two links together**. This device and the devices linked with it join the other link; the other device asks you first, always. -> link
- **Replace your old self**: a device that links again (after a reset or a new install) under the same name can take the place of the old one: the Accept question has a box "This is your old …: remove the old one", and the device list shows **Old …? Remove it**. -> link
- **Libraries: pick them yourself**: Use this device's own drives lists the drives' folders with nothing ticked. **Save** only saves; **Scan now** reads them. -> settings

## news:0.51.0 | Settings in 8 groups
- Settings has the same 8 groups as on the PC: Library, Locks, Watching, Devices and link, TV, Show info, Accounts and Plex, AniBox, and a separate **Tools and fixes**. On the phone each group has its own page and a short status sits on top; on the TV the groups are a list beside the page. -> settings
- **Find a setting** on the phone finds a row by its name. -> settings
- One switch, **Show newer and advanced settings** (Settings → AniBox), replaces Simple mode and Labs. Spoiler-free mode has its own row under Watching. -> settings
- **Forget share passwords…** (was Sign in again) and the device addresses moved to Devices and link → Advanced, and Forget asks first. Signing out of Plex asks first too. -> settings

## news:0.50.0 | Key keeper only with a yes
- **This device keeps the keys** now asks first. With a key keeper, it has to accept the hand-over. With none yet, the PC that joined first (then the Shield, then the phone the others joined) has to accept. Both screens show the same 6 digits. -> link
- A device that names itself key keeper without that yes is refused. Update all your devices: older ones still hand the keys over without asking. -> link

## news:0.49.0 | Max linked devices
- **Settings → AniBox Link → Max linked devices**: the most devices your link may have. No limit at first. When it's full, new devices can't link; devices already linked always stay. -> link
- Who sets it: the key keeper; without one the PC that joined first, then the Shield, then the phone the others joined. Update all your devices: older ones ignore the limit. -> link

## news:0.48.0 | Safer linking
- One-tap linking shows **6 digits** that someone in between can't fake. Update AniBox on all your devices: one tap works only between 0.48 / 1.78 and newer. -> link
- **Always accept** works only at home and only for devices on your home network; **Accept everywhere** lasts 10 minutes. On the TV, **Decline** is picked first. -> link
- A code works once, and after 5 wrong codes no new one shows for 10 minutes. -> link
- Two devices that both have linked devices of their own no longer link with each other. -> link
- Link from anywhere: the phone keeps going while it's in your pocket, Stop works while looking, and switching the link off closes the code. -> link

## news:0.47.0 | Link from anywhere
- The first link no longer needs the same Wi-Fi: **Settings → AniBox Link → Link from anywhere** shows a 12-character code for 10 minutes; type it on the other device, on any network. Off until you press it, and it works once. -> link

## news:0.46.0 | Link with one tap
- Devices on the same network link with one tap: tap **Link with …**, and the other screen asks **Link with …?** with 4 digits to compare. Press **Accept** there. The 6-digit code still works. -> link
- New in **Settings → Phones, PCs and TVs**: **When another device asks to link**: **Ask me** or **Always accept**, only at home or everywhere. -> link
- **Rename** this device for your other devices, in the same place. -> link

## news:0.45.0 | Reset to clean install
- **Settings → Reset to clean install** starts AniBox fresh on this device, as if just installed. Your videos stay; downloads too if you tick it. -> reset
- Removing a download, a shared folder, a sign-in or a key now asks first. -> downloads

## news:0.44.2 | Updates before the setup
- The first screen, before anything is set up, shows the version and **Look for an update**, so a new AniBox can be installed right there. It also looks by itself once a day. -> updates

## news:0.44.1 | The link window fits the TV
- **Link a phone or PC** on the TV puts the QR code, name and code on the left, always fully visible, and the rest on the right (it scrolls there). Phones show it as before. -> link
- Fixed: on the Shield, **Scan now** stopped with a red line that only read "…home.Extras", so the library on the device wasn't updated since 0.38.0. One pattern for extras' names was written in a way Android refuses. Errors there now say what happened in words. -> homebase
- Picking the AniBox Sync folder on a share by hand: open the folder and tap **Use this folder**, it's always there now, also while the folder is still empty. The library shows up once the device that keeps it has scanned. -> sync

## news:0.44.0 | Link without a library, share several folders
- Linking no longer needs a library: a device without one shows **Link with …**, and **Settings → Link a phone or PC** has **Link with another device** to type the other screen's code. The setup shows this device's own code too. -> link
- **Share my files** takes several folders: **Add a folder** adds one more, each has its own **Remove**. -> sync

## news:0.43.0 | A key keeper for AniBox Link
- New switch in AniBox Link: **This device keeps the keys**. Turn it on for one device that's usually on, like the Shield. Then only that device can hand out a new link key, so a lost phone can't fake one, not even to a device that was off when you removed it. -> away
- Only one device keeps the keys: turning it on somewhere else moves it there (the old one must be reachable). With the switch off everywhere, the link works as before. If the key keeper is gone for good, link your devices once more. -> away

## news:0.42.0 | Four open points fixed
- A phone restored from a backup now keeps its settings and Sync folder (it only asks for the shares' password again) and still makes its own id and link. -> sync
- **Remove** in AniBox Link: devices that were off at the time get the new key when they're back (within 30 days), and the removed device can't pose as one of them. -> away
- AniBox Link now also works over **IPv6**, so it reaches your devices on more mobile and home connections. No relinking needed after this update. -> away

## news:0.41.0 | Fixes from a full review
- **AniBox Link**: the Shield can now really open its router port, the linking code can't be worked out from a recording, a link that broke on one side heals at once, and "Keep the link on" works on phones too. Update all your devices together, then link once more. -> away
- Playing: **Try again** works when the very first episode fails, tuning into a channel near an episode's end no longer marks it watched, and saving your place no longer stutters the picture. -> sync
- The Sync folder: copies no longer grow without end, the Shield keeps the PC's shows of libraries it doesn't scan, a drive that hiccups during a scan no longer drops shows, and phones no longer make a backup copy on their SD card. -> sync
- A new phone restored from a backup gets its own id and link instead of the old phone's. More texts in German. -> sync

## news:0.40.0 | AniBox Link: your devices from anywhere
- **AniBox Link**: your phone, the Shield and the PC reach each other from any network, built in and free: no VPN app, no account. Linking once by QR code or 6-digit code hands over the link key; devices that were never linked get no answer. -> away
- The Shield keeps the link on, asks the router to open one port and passes data along for your other devices. Your phone uses it while AniBox is open (and for a running download). -> away
- **Settings → AniBox Link** lists your linked devices and how each is reached, and **Remove** shuts out a lost phone. Devices linked before this version need linking once more. -> away

## news:0.39.0 | Extras online and YouTube
- A show's **Extras** also shows its official trailer, PVs and openings and endings without credits on YouTube, as far as the PC has found them. Tap one to open it in the YouTube app; nothing is downloaded. With **Show missing extras** on at the PC, the ones not in your folders say "missing". -> show
- **Where to watch** always shows **YouTube**: free on official channels (they may not play in every country), and to rent or buy where YouTube offers it, following the PC's choice. -> where

## news:0.38.0 | Extras: openings, trailers and bonus videos
- A show's page has an **Extras** row: openings and endings without credits, trailers and PVs, bonus videos. Tap one to play it; nothing is marked as watched and nothing plays on after it. Library cards say "12 episodes + 3 extras". -> show
- They come from the PC (1.66), and **Let the Shield keep the library** finds them on the drives too (folders like NCOP, Trailers, Bonus, Extras, and names like NCOP1, PV2, "-trailer"). They never count as episodes. -> homebase

## news:0.37.0 | Shows: one per folder or every video folder
- **Libraries …** has a new **Shows** choice per library, like on the PC: **One per folder** (everything below a show's folder belongs to it) or **Every video folder** (each folder with videos is its own show, season folders stay with their show). The first time, it follows the PC's choice. -> homebase

## news:0.36.4 | Remove a shared folder
- **Settings → Share my files → Remove the folder** takes the shared folder out again. Sharing switches off, and your other devices stop seeing its videos after their next sync. Nothing in the folder is changed. -> sync

## news:0.36.3 | Start without a PC works
- **Start without a PC** and **Make the AniBox Sync folder here** work now. The cause, found with your debug info: one of AniBox's folder-name rules was written in a way Android can't read, so reading the drives stopped before it began.
- **Copy debug info** next to **Send debug info** (in the setup and in Settings): the report goes onto the clipboard to paste anywhere.

## news:0.36.2 | Setting up without a PC
- **Pick the folder** and **Start without a PC** no longer close the app. If a step goes wrong, the reason shows on the screen with **Send debug info** right there.
- An **AniBox Sync** folder that was made but is still empty is found and used, instead of a second one being made.
- The setup texts no longer assume a PC: the Shield or a phone can keep the library by itself.
- If AniBox closed by itself last time, it offers **Send debug info** the next time it opens. The report is also saved in the AniBox Sync folder under reports, so the PC can open it.

## news:0.36.1 | Link window and addresses
- **Link a phone or PC** on a phone held upright: the QR code sits on top and the name, address and code under it, instead of a narrow column broken letter by letter. -> link
- **Settings → Host addresses**: when a device is listed under an address, you say whether it is the **Home address** or the **Tailscale address** (or **Neither**) instead of typing it again. -> addresses

## news:0.36.0 | Every device a host
- When the Sync folder can't be reached, AniBox now tries the other copies it knows and says which one it uses. With none reachable, it uses this device's own copy and sends what you watched later. -> sync
- The Shield keeps a **backup copy** of the Sync folder on its first drive when the Sync folder is on another device (Settings, switch on by default). -> homebase
- A show whose files are on more than one device names the device on every episode, and greys out what's on a device that's off right now. The Library has a **Plays now** filter. -> library
- Episodes on the PC's own disks play here too while AniBox is open on the PC with **Share my files** on. -> library
- **Share my files** on this device (Settings, off until you turn it on): pick a folder, and your other devices play its videos while AniBox is open here, under "From <this device>". Only at home or on your Tailscale. -> sync

## news:0.35.2 | Linking checked by the other device
- **Link a phone or PC**: the code is now checked by the device that shows it, while you type it. Nothing on the Wi-Fi can work it out any more, and after 5 wrong tries a new code shows. Update every device: older versions can't link with this one. -> link

## news:0.35.1 | Fixes from the final review
- **Link a phone or PC** shows a new code each time it opens; it only works while that screen is open. A wrong code now says so. Turning the phone keeps the same code, and two devices claiming to be the same one are refused. -> link
- **Play** follows a changed "Skip filler episodes" at once. 29.97 fps videos switch the TV to 59.94 Hz. -> player

## news:0.35.0 | Fillers, spoiler-free and 24 Hz
- Filler and recap episodes are marked, and Settings can pass over them and skip recaps and previews. The show page says how much is left. -> skip
- **Spoiler-free mode** hides titles and pictures of episodes you haven't seen. **Labs** hides the newer extras. -> show
- Subtitle timing per show: −0.1 s / +0.1 s in the player's subtitle list. **Info** in the player shows the decoder, dropped frames and the buffer. -> player
- On the TV, **Match the TV to the video's frame rate** switches to 24 Hz for anime, so pans don't judder. -> player
- Linking asks for the 6-digit code shown on the other device, which proves it's yours. Smart downloads remember what you watched while the app was closed. -> link

## news:0.34.0 | Fixes from the final review
- A profile without an emoji or photo shows a person symbol instead of a letter. -> profiles
- Linking shows where a library was found, and a 6-digit code says when no device was seen yet. -> link
- Kids profiles can't change shows or collections for everyone, and a profile with a PIN hides the Watch Next row on the TV home screen. -> profiles
- Smart downloads count what the chosen profile watched. Movie night says why it couldn't start, and the limit counts per phone. -> downloads

## news:0.33.0 | Easier linking
- The Shield now finds its own drives right away. Choose the drive and folder from a list instead of typing them. -> link
- **Settings → Link a phone or PC** shows a QR code and a 6-digit code. The phone, the Shield and the PC find each other on your Wi-Fi. -> link

## news:0.32.1 | Version in the file name
- Each release's app file now has its version in the name, like AniBox-0.32.1.apk. AniBox.apk is still there too, so the Downloader address and updates in Settings keep working. -> updates

## news:0.32.0 | More like this and Surprise me
- A show's page ends with **More like this**: shows AniList recommends, yours first, with All, On my server, New to me or Server + my services. Your pick is kept. -> show
- The dice at the top of Home and Library picks a show at random from the libraries you choose. -> surprise

## news:0.31.0 | Discover, cast, watch order and Movie night
- Home shows what's new this season and what AniList recommends because of shows you finished; Discover has every season and your year in anime. -> extras
- A show's page lists its characters with their voices and a trailer, and the franchise in watch order with what's next. -> show
- Movie night on the Shield (Settings): friends scan a code, pick episodes in their phone's browser, and they play after what's on now. -> extras

## news:0.30.0 | Your profile, your look, History and picking several shows
- Home greets you with your profile's picture, frame and banner from the PC. Tap it for your profile page with a few numbers. -> profiles
- Light or dark, bigger text and Simple mode per profile on this device (Settings → Look). Simple mode hides Review and the lock settings. -> profiles
- Hold a poster in the Library to pick several shows: change their title, lock, watched state, collection, hide them from a kids profile, check their matches, or see which lack your subtitle languages. -> library
- Make, rename, pin and delete your own collections, and filter the Library by collection. -> library
- History lists what you changed on this device, with Undo. -> review
- On a show's page: Title language, Collections, Watch again (one episode, nothing plays on) and Start again from here. -> show

## news:0.29.0 | Titles you picked on the PC
- A title language you pick for a show on the PC (Romaji, English or German) now shows here too, also when the Shield keeps the library itself. The second title under a show's name, and in the info files for Plex, is romaji, never Japanese script. -> show

## news:0.28.1 | Your own signing key
- AniBox is now signed with your own key. Uninstall the older AniBox once on each device, then install this one; after that, updates install normally again. -> updates

## news:0.28.0 | Two subtitle languages
- **Second subtitle language** in Settings → Player: a second language at the top, the normal subtitles at the bottom, when the episode has both. The player's subtitle list switches between one and two. -> player

## news:0.27.0 | Your subtitle look
- **Subtitle look** in Settings → Player: size, position, font, colour and background of plain subtitles, the same choices as on the PC. -> player

## news:0.26.0 | Smarter TV and phone
- On the TV: your shows in the Shield's **Continue watching** row on the home screen; select one and it plays on. -> player
- **Voice search**: the microphone in Library search, and on the TV the remote's mic button. -> library
- **Smart downloads** keep the next episodes on the phone and remove watched ones (Settings). -> downloads
- A **notice** when new episodes of a show you watch arrive. -> extras
- **AniSkip** openings for episodes without skip marks, and a **Sharper picture** (Anime4K) in Settings → Player. -> skip
- A **First test** in Settings: try each step and send one report. -> checksetup

## news:0.25.0 | Where to watch
- **Where to watch**: which streaming services in your country have a show, on its page, in search and on Home. -> where
- The Library's **Filter** can show only what's on your services. -> where

## news:0.24.0 | Help inside the app
- A **Help** page with every topic, for the TV and the phone. -> start
- The **?** next to a page's title opens help for that page; on the TV the menu button of the remote does too. -> library
- Help in English and German, following the device's language.
