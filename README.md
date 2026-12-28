<p align="center"><img src="fastlane/metadata/android/en-US/images/icon.png" width="128" alt="Compy icon: a dinosaur seen close up"></p>

# Compy

An unofficial, native Android client for [Rex](https://rex.superlogical.com), written in Kotlin
with Jetpack Compose. It shows a Rex server's sessions, windows and panes on a phone, a foldable
or a tablet, with live terminals drawn through libghostty-vt.

![An unfolded foldable: the session list beside three panes, a shell and two coding agents at work](docs/screenshots/panes.png)

## What it does

- **Your Rex sessions, as they are.** Sessions, windows and panes live on the Rex server, so they
  are the same here and in the Rex app. Drag panes to resize, move, split or close them, and keep
  all your servers in one list, each with a name and an icon you choose.
- **Getting around.** Tap a window's title, or hold the search button, to go to any session,
  window or pane on any server by typing a few letters; what needs you and what you used last
  come first. Close something by mistake and **Undo** brings it back as it was, for about a
  minute (Rex with API revision 20 or later). Hold a session's name to drag it up or down the
  list, and mute a window whose alerts you don't need. Hold a window in the session list to mark it unread.
  Choose **More → New block** for a window or a split to the right or below. Hold **+** in the
  overview to pick a window type. A tap on **+** still opens a terminal.
- **Markdown.** Open a Markdown file for a rendered preview or switch to source. On hosts with
  the [Renux plugin](https://github.com/zenodea/renux/blob/feat/browser-block/docs/blocks/README.md#native-blocks),
  choose **Markdown** for a live document pane. Tap the filename to open another project file.
- **Renux tools.** Neovim, Yazi, Lazygit and System monitor use their terminal interfaces. When a
  plugin is missing, “Launch in terminal” requires the corresponding tool on the host. File browser
  and File viewer appear when Rex offers them.
- **Browser** shows the active Chromium tab from the [Renux browser block](https://github.com/zenodea/renux/blob/feat/browser-block/docs/blocks/browser.md)
  over Kitty graphics. Keep the local Renux owner running on the host. Other attached clients can
  see and control the same page. Use the link button to open the host’s address prompt, then enter
  a full HTTP(S) URL in the pane. This is separate from **File browser**.
- **Terminal controls.** Tap **⌘** at the bottom left of the focused terminal for commands or
  the keyboard at the bottom right to type. Extra keys appear only with the on-screen keyboard.
- **Keep offline.** Tap the bookmark to save the pane and refresh its copy while it’s open and
  connected. Tap again to stop updates without deleting the copy. Hold the bookmark to open
  Saved panes. A different conversation needs its own bookmark. The phone keeps up to 40 copies
  within 64 MB, dropping older copies to make room.
- **App colors.** Pick a theme under **Settings → Appearance → App colors** to keep the same
  interface colors across hosts, or match the terminal.
- **A keyboard works as it does on a computer.** With one attached, the keys your Rex config
  binds do the same here: single keys, sequences such as `ctrl+a` then `c`, and modes. Copy mode
  selects with Vim's keys, or by touch from a bar at the foot of the pane.
- **One pane at a time.** Tap with two fingers to give a pane the whole screen, swipe with two
  fingers to the pane beside it, and use the small map in the corner to jump to another.
- **The host's web pages and files.** A tap on a `localhost` link forwards that port to the phone
  and opens it. A tap on a file a program prints shows it: its text at the line named, a picture,
  or a PDF page by page, to save, share or open in your editor in a pane beside it. Browse the
  host's folders, with the ones you used lately at the top, and download a whole folder.
- **Fast terminals.** Text is drawn with libghostty-vt, with scrollback, find, links, pictures
  a program shows with the kitty graphics protocol, and your own font. Pick from thirty-one
  themes, each with a dark and a light side, or match the host's colors. A key bar and a command
  palette make them usable by touch.
- **An eye on your agents.** The Activity view sorts every pane into Needs you, Errors, Working,
  Finished and Quiet. Compy tells you when an agent needs you, finishes or fails, and you can
  reply from the notification. A widget and a Quick Settings tile show the same.
- **Agents as a chat.** Read a Claude Code, Codex, Pi or Rip pane as a conversation and type
  back. It needs a one-time [setup on the host](#agent-chat), which takes one tap.
- **Photos and files from the phone.** Insert a photo, a picture from the camera or a file into
  a pane or a chat message: it is sent to the pane's computer and its path is typed for you.
  Share files or text to Compy from another app and they go to the pane you pick.
- **Private.** No telemetry, a biometric lock, and optional screenshot blocking.

| An agent's conversation as a chat | The Activity view | Alerts, and the tile |
|---|---|---|
| ![A chat with an agent: its formatted replies, tool calls folded into single lines, and a thumbnail of an image it read](docs/screenshots/chat.png) | ![Panes sorted by state: Needs you, Errors, Working, Finished and Quiet](docs/screenshots/activity.png) | ![The notification shade with Compy's tile and six alerts, one of them open with a Reply button](docs/screenshots/alerts.png) |

![The Settings screen, with colors matched to the host's terminal and the six app icons](docs/screenshots/settings.png)

## Installing

You need Android 14 or later, and a Rex server to connect to; see
[Rex's documentation](https://www.superlogical.com/rex/docs). Compy reaches servers over
Tailscale.

1. Download the latest APK from the [releases page](../../releases) and open it. These are test
   builds for now. Or [build it yourself](#building).

2. Install the Tailscale app on your phone and join the same tailnet as the computer running Rex.

3. On that computer, serve Rex over the tailnet and show a pairing code:

   ```sh
   rex server tailscale on
   rex server tailscale pair
   ```

4. In Compy, tap **Scan pairing code** and scan what it shows, or type the `ts.net` address.

A host can also be reached over SSH, with no Tailscale and no Rex listener to set up: type
`user@host` as the address. Compy shows a key of its own to add to `~/.ssh/authorized_keys` on
the host, and asks you to check the host's key the first time.

Sending files to a pane needs Rex with API revision 11 or later on the host. Questions a Rex
action asks with `rex.ui.pick` or `rex.ui.input` show in Compy from revision 17.

### Agent chat

**Update the host helper to version 7** in Compy to load chats with large messages and images. The helper checks which
conversation belongs to the requested pane, never guessing from the newest file in a project.
For Rip, Pi and Codex it needs `lsof` or Linux `/proc` access to identify a single transcript
open for writing by the foreground process. Claude Code uses its per-process session record.
If the agent closes its file between writes or the match is ambiguous, use the terminal while
Compy keeps checking. Drafts and attachments stay with the original chat.

Rex doesn't share agents' conversations with clients, so Compy reads them through a small action
on the host. Open an agent's chat in Compy and tap **Set up**. Compy runs the setup on the host
in a terminal no window shows: it saves `compy.lua` in `~/.config/rex`, adds one line that loads
it to the `init.lua` Rex reads (unless one is there already), reloads Rex's config, and closes the
terminal. The chat then shows up by itself. If that fails, Compy says which step failed.

The setup needs `/bin/sh` on the host, so it doesn't work on Windows, and it reloads the Rex server
that `rex config reload` reaches there, normally the one Compy is connected to. Instead you can tap
**Copy command** and run what it copies in a shell on the host, or do the same by hand with
[`rex/compy.lua`](rex/compy.lua), from a clone of this repository:

```sh
cp rex/compy.lua ~/.config/rex/compy.lua
echo 'pcall(dofile, os.getenv("HOME") .. "/.config/rex/compy.lua")' >> ~/.config/rex/init.lua
rex config reload
```

It reads only the transcript of the agent running in a pane. When a Compy release brings a newer
`compy.lua`, a small line under the chat offers **Update**, which runs the same setup again.

## Building

You need JDK 21, the Android SDK (platform 37, NDK 27.1, CMake 3.22) and Zig 0.17.

```sh
git clone --recurse-submodules <the address of this repository> compy
cd compy
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Debug builds also accept `http://` addresses, for a local test server. Signing and publishing a
release is described in [docs/RELEASING.md](docs/RELEASING.md).

`./gradlew :app:testDebugUnitTest` runs the tests. Those in `app/src/test/java/dev/compy/live`
run the app's own protocol code against a real Rex server and a real SSH server, and are skipped
unless `COMPY_LIVE_REX` and the `COMPY_LIVE_SSH…` variables name a throwaway rig; each test file
says what it needs. Never point them at a server you work in.

## Layout

| Path | What it holds |
|---|---|
| `app/src/main/java/dev/compy/` | Where the app starts, and the state its screens share |
| `…/ui/` | The app's frame and its single screens: the session list, the agent board, saved panes, adding a server |
| `…/ui/workspace/` | The workspace: panes, splits and floating panes, the top bar, window overview, and what a pane's actions do |
| `…/ui/chat/` | Agent chat: the conversation, its pictures and its Markdown |
| `…/ui/keybar/` | The key bar and its editor |
| `…/ui/palette/` | The command palette and Go to Anything |
| `…/ui/settings/` | Settings |
| `…/ui/files/` | Files on the host: previews and the folder browser |
| `…/ui/insert/` | Photos and files sent from the phone: the pickers, what is attached, upload progress |
| `…/ui/common/` | Parts every screen uses: buttons and dialogs, the app's colors, program icons, motion |
| `…/term/` | The terminal view, the terminal model on libghostty-vt, keys, links and paths, copy mode, themes, fonts |
| `…/rex/` | The Rex protocol: the control connection, the layout model, keys and shortcuts, the actions Rex asks for, port forwarding, SSH |
| `…/rex/stream/` | A pane's live terminal stream |
| `…/rex/agent/` | Agent transcripts, read for chat |
| `…/rex/files/` | Uploads, downloads and folder listings on the host |
| `…/system/` | What runs outside the app's screens: alerts, the background connection, the widget, the tile, sharing, app icons and shortcuts |
| `…/data/` | Settings and saved panes, as kept on the phone |
| `app/src/main/cpp/` | The bridge from Kotlin to libghostty-vt |
| `app/src/main/assets/` | Bundled fonts, and the credits for the program icons |
| `app/src/test/` | Unit tests, in the same folders as the code they test |
| `rex/` | What runs on the host, bundled into the app: `compy.lua` for agent chat, `prompt-marks.sh` for prompt jumps |
| `scripts/` | The libghostty-vt build, and generators for the app and program icons |
| `fastlane/` | The store listing and changelogs |
| `docs/` | How to release, and these screenshots |
| `third_party/ghostty` | Ghostty, for its terminal library |

## License

Apache 2.0; see [LICENSE](LICENSE). Bundled fonts and icons keep their own licenses, noted beside
them.
