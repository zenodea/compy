# Compy and Renux: what differs

Compared on 2026-12-01. Renux is `~/Documents/renux` at `4295bfc` (`main`) plus the work not yet
committed on `feat/small-improvements` that day. Compy is `61f9c6e` plus the changes listed under
"Closed on 2026-12-01" below. The first comparison was on 2026-11-17, with Renux at `9dc1a66`.

Each Compy "no" was checked against the code. The Rex calls behind the closed gaps were run
against a disposable Rex server (`rex 0.0.1794913397` in November, `rex 0.1.0-snapshot.2588` in
December), not only read from Renux.

## 1. Closed on 2026-12-01

What Renux gained between 2026-11-17 and 2026-12-01, and Compy has now.

| Gap | What Compy does now | Where |
|---|---|---|
| A host has a name and an icon | **Name and icon** in a server's menu: the name, and one of the same twelve icons, saved under the names Renux uses. The icon shows in the sidebar and on the agent board | `data/Settings.kt` (`HostIcon`), `ui/common/HostIcons.kt` |
| Reorder hosts | **Move up** and **Move down** in a server's menu. The order is the order everywhere | `AppState.moveServer` |
| Group the agent board by host | **By host** beside **All** and **By session**, shown with more than one server. Each group is under its host's icon and name | `ui/AgentBoard.kt`, `Settings.boardGroup` |
| A card of a window's panes | Hold a window in the sidebar: its name, how many panes, and each pane with its program, its folder or what it says, and its state in a word. A tap goes to that pane | `ui/Sidebar.kt` (`WindowPanes`) |
| Questions a Rex action asks (`rex.ui.pick`, `rex.ui.input`) | A sheet over any screen: text to type, one to pick, several to tick, or pick one or type something else. Typing narrows the list. Closing it answers "cancelled". Answered on another device, it closes here | `rex/ClientPrompt.kt`, `ui/workspace/PromptSheet.kt` |
| Rex API 17 on the main connection | Was 11. Every message Compy reads has the same shape at both, compared on a live server; 17 only adds the questions above | `RexControl.API_REVISION` |
| Save a previewed file | **Save to phone** in a file's sheet saves it to the phone's Downloads | `ui/files/PaneFiles.kt` (`save`) |
| An underline's own color (SGR 58) | Drawn in it, so an editor's red wave under an error is red. The five styles were already drawn | `cpp/compyterm.c`, `term/UnderlineColor.kt` |
| All Powerline separators | U+E0B4 to U+E0BF too: half circles, corner triangles and their lines | `term/BoxDrawing.kt` |
| Close Session in the palette | **End session…**, which asks first | `ui/palette/CommandPalette.kt` |

Differences from Renux in how these work:

- A host with no icon chosen shows the server icon. Renux shows a laptop for the computer it
  runs on, which a phone never is.
- The window card has one style, Renux's "List". Renux also has "Layout", "Peek" and "Timeline".
- A question waits while Compy is in the background and shows when it is next opened, if nobody
  answered it elsewhere first.
- An underline's color is kept at five bits a channel, so a cell stays four numbers.

### Closed later on 2026-12-01

| Gap | What Compy does now | Where |
|---|---|---|
| Keyboard shortcuts from the host's config | With a keyboard, a key the Rex config binds runs its action here: single keys (`ctrl+alt+h`), sequences (`ctrl+a` then `c`), and modes (`resize/h`), where only the mode's keys do anything until Enter or Escape. The pane's corner shows the mode, or the start of a sequence. A sequence bound to a Lua function goes to the server with the keys before it. Works from the key bar and the phone's keyboard too | `rex/KeyChords.kt`, `WorkspaceController.shortcut` |
| Renux's built-in keys | `ctrl+shift+c` and `ctrl+shift+v` copy and paste, `ctrl+=` `ctrl+-` `ctrl+0` size the text, `ctrl+shift+f` finds, `ctrl+shift+space` starts copy mode | `WorkspaceController.OWN_KEYS` |
| `pane.resize`, `pane.balance`, `client.mode.enter`, `client.mode.exit` | Carried out, with Renux's arithmetic | `rex/PaneNeighbors.kt` |
| Copy mode | A copy of the pane that holds still, a cursor moved with Vim's keys, character, line and block selections, search, `y` to copy. Every key in Renux's table, checked by Renux's own tests. From the palette, `ctrl+shift+space`, or the `pane.copy_mode.` actions | `term/CopyMode.kt`, `term/CopySession.kt` |
| Download a folder, or a file of any size | **Save to phone** in a file's sheet streams one file whatever its size. The download button in the folder browser streams the folder shown with everything in it, and its progress, with a cross to stop it, shows over any screen just above the keys and tabs | `rex/files/FileFetch.kt`, `system/Downloads.kt`, `ui/common/TransferCard.kt` |
| Port forwarding | A tap on a `localhost` link in a pane forwards the port and opens it in the phone's browser. **Forward a port…** lists what the pane's programs listen on, takes a typed port or link, and lists the forwards open, each with **Close** | `rex/PortForward.kt`, `ui/PortsSheet.kt` |
| SSH hosts | Add a server as `user@host` or `ssh://user@host:port[/socket]`. Compy signs in with a key of its own, shown to copy into `authorized_keys`, and asks before trusting a host's key | `rex/Ssh.kt`, `system/SshKeys.kt` |
| Mute a tab | **Mute** when a window is held in the sidebar, in the palette, and as `client.tab.mute`: no alert, notification or bell from it until Compy is closed | `ServerConnection.toggleMuted` |

Differences from Renux in how these work:

- Renux runs the `rex` program for a forward and for SSH. A phone has neither `rex` nor `ssh`,
  so Compy speaks both itself: a forward is a tunnel block and `rex.data.bytes.v1` streams, read
  off the Rex CLI's own traffic, and SSH is a library (JSch, with Bouncy Castle for Ed25519).
- Over SSH nothing listens on the phone. Each connection to Rex is a channel inside the SSH
  connection. A port on the phone's loopback would let any other app reach the host's shell.
- Renux uses the SSH keys, agent and known hosts of the computer. Compy has one key of its own,
  kept encrypted on the phone, and its own record of the host keys it was told to trust. An
  address always names its user, as there is no SSH config to find one in.
- A forward works while Compy runs. With background alerts off, Android may pause Compy while
  the browser is in front.
- Copy mode's cursor can also be placed with a tap, and the view scrolled with a finger.
- A rectangle selection and `client.key` with a prefix follow Renux's messages but were not
  watched working on a server.
- Compy tells Rex which actions it carries out, with its `client.keymap` request, so
  `rex -C <phone> actions` lists them and `rex -C <phone> do client.tab.next` works from the
  computer. Renux tells Rex none, so Rex lists nothing for it.

### Closed on 2026-12-17

When the 0.2.22 release line and the renux parity work were joined, the release line's file
preview (`ui/FilePeek.kt`) and folder browser (`ui/palette/Navigator.kt`) were left with nothing opening
them. What only they could do now lives in the file sheet and folder browser everyone uses, and
they are gone.

| Gap | What Compy does now | Where |
|---|---|---|
| Turn the pages of a PDF in the preview | The file sheet shows a PDF a page at a time, as wide as the sheet, with previous and next buttons, a sideways swipe and "Page 2 of 14". A PDF of up to 40 MB is fetched for it, and a larger one says so | `ui/files/PdfPreview.kt`, `PaneFiles.pdfPreview` |
| Download a folder | The folder browser's download button, for the folder shown, also when a path tapped in a pane turns out to be a folder | `ui/files/FolderBrowser.kt` |
| Recent folders | Recorded on **Go to this folder**, and on typing a path, as the folder it is in. The newest twelve are kept | `ui/files/RecentFolders.kt` |
| Open in editor | The new pane is started running the editor, through the person's own shell, instead of having the command typed into a shell that might not be ready. Under nushell the typed command was dropped | `ui/files/EditorLaunch.kt` |

Differences from Renux in how these work:

- A folder is downloaded one file at a time, each file whole or not at all. One that can't be
  read is left out and counted, and a phone too full for the next file stops the download with
  what came kept. Stopping it, or losing the connection, also keeps the files that came whole.
- The editor pane closes when the editor does, and stays open to show why when the editor fails
  at once, such as when it isn't installed. The editor setting is split into words as a shell
  would, without expanding variables, and the path is passed as one word whatever it holds.
- Recent folders are one list for every server, as the release line kept them, so a folder
  from another host may not exist on this one: the browser then says so.

## 2. Closed on 2026-11-17

| Gap | What Compy does now | Where |
|---|---|---|
| Rex asks the client to carry out an action | Carries out about 70 of them: tabs, panes, find, text size, prompt jumps, page scrolling, the palette, the overview, sessions. Before, only `session.select` | `rex/ClientActions.kt`, `ui/workspace/ClientPerformer.kt` |
| File peek | A file link a program prints opens the file's sheet when tapped. Any path on screen: hold it, then **Preview file**. Shows text with the named line marked, a picture, or a PDF a page at a time. **Open in editor** starts the editor in a new pane beside it | `rex/files/FileDownload.kt`, `term/TerminalPaths.kt`, `ui/files/FileSheet.kt`, `ui/files/PdfPreview.kt`, `ui/files/EditorLaunch.kt` |
| New panes start in the right folder | A split, window or floating pane starts in the folder of the pane it came from | `ServerConnection.shellIn` |
| Go to Directory, Insert Path, recent folders | A folder browser on the host, in the palette as **Go to directory…**, **Insert path…** and **Open file…**. The folders gone to or typed lately are at its top | `ui/files/FolderBrowser.kt`, `ui/files/RecentFolders.kt` |
| Go to Anything | One search over every session, window and pane on every server. From a session, a search also finds recent folders | `ui/palette/GoToAnything.kt`, `ui/palette/GoToRanking.kt` |
| Reorder sessions and windows | Hold a session's name or a window in the list, or a tab, to move it | `ui/Sidebar.kt`, `ui/workspace/Workspace.kt` |
| Move a pane to an existing window | **Move to window…** in the pane menu and the palette | `WorkspaceController.moveToWindow` |
| Rename a pane | **Rename pane** in the pane menu and the palette | `ServerConnection.renameBlock` |
| Close other panes | In the palette | `ui/palette/CommandPalette.kt` |
| Rounded selection | A selection is one shape with every corner rounded, filled once, so its lines meet with no seam | `term/SelectionShape.kt`, `TerminalView.drawSelection` |
| Sextant block characters | U+1FB00 to U+1FB3B are drawn by Compy, on whole pixels | `term/BoxDrawing.kt` |
| Clipboard pictures and files | Paste sends a copied picture or file to the pane's machine, and Rex types its path | `WorkspaceController.pasteClipboard` |

Differences from Renux in how these work:

- Compy previews a printed path from the selection menu, not on a tap, so a tap on ordinary
  text still goes to the terminal. Renux uses Ctrl+click.
- The file preview has no syntax colors.
- A renamed pane's name shows in Rex and Renux. Compy's panes have no title row to show it in.
- Compy finds a pane's folder from the server when its shell doesn't report one. Renux only
  uses what the shell reports.

## 3. Still missing in Compy, and worth having on a phone

### Keys

| Renux | Compy today |
|---|---|
| A list of the keys that can follow a prefix | The prefix alone is shown, not what can follow it |
| Shortcut editor: record a key for any action | None. Shortcuts come from the host's Rex config |
| `pane.copy_mode` keys changed with bindings in the `copy` mode | Copy mode's keys are fixed |

### Files

| Renux | Compy today |
|---|---|
| Upload progress shown at the cursor | A bar in the share sheet; only "Uploading…" from a pane |
| Quick Look: a list of the files and links on screen | Hold a path, then **Preview file** |

### Sessions, tabs and panes

| Renux | Compy today |
|---|---|
| Autobalance pane sizes | No. There is "Arrange panes" |
| Sidebar filters: by host, and agents only | Search field and the Activity view |
| A tab can list every program in its window | Hold a window in the sidebar |
| The window card as a drawing of the layout, the last lines of each pane, or a timeline | The list only |
| Drag a host or a window in the sidebar | **Move up** and **Move down** in their menus |
| Group the overview's tabs by host | Compy's "All windows" is of one session, so there is nothing to group |
| Overview: a dot per agent on each tab, `x` closes, `c` opens, group by session | "All windows" exists with live previews. *Not compared in detail* |

### Terminal

| Renux | Compy today |
|---|---|
| Select All in Pane, copy on select | Neither |
| Copied text lifts off the pane with a glint | No animation |
| Cell backgrounds filled as one shape per color, on the screen's pixels | Each row fills its own. Even at normal size; may show seams in a pane drawn scaled (pinched, or keeping another device's size) |
| Visual bell | A haptic tick only (`ui/workspace/Workspace.kt`) |
| Custom themes: make, edit, import; a light and a dark theme that follow the system | Nine fixed color choices, one of them "match the host" |
| Settings for font smoothing, bold and italic style, blink interval, cursor text color, selection colors, padding and its color, a generated 256-color palette, cursor in inactive panes | None of these. Padding is a fixed 8dp |
| Trusted link schemes, such as `vscode://` | No |
| 137 program icons, including pi | 77, no pi (though Compy shows Pi's chat) |
| Program icons with or without a tile, wide or square, stacked, with a gradient, rim light and gloss | One look: a square tile |
| Terminal themes picked from preview cards | A list of names |
| Font features (`ss01`, `-calt`), and bold and italic fonts of their own | A ligatures switch; one font draws every style |

*Not verified:* whether Compy shows notifications that programs raise themselves (Renux has a
"terminal notifications" switch). A search for OSC 9 and 777 found nothing in Compy.

### Servers

| Renux | Compy today |
|---|---|
| Says when a later Rex has been released than a server runs | No |
| Pings every 20 s and reconnects after 45 s of silence (`src/rex/ws.zig:15`) | Pings every 120 s, on purpose, to match the server's own ping (`AppState.kt`). A dead connection is noticed later |
| Diagnostics page | "Copy debug details" in About |
| Developer page for experiments | None |
| Declares its own actions to the server, so `rex -C NAME actions` lists them | Neither app does this. Rex still passes requests on without it |
| SSH with a password, a passphrase, an agent, or a key brought from elsewhere | Compy's own key only |

## 4. Renux only, and not for a phone

Shaders and the cursor smear, window transparency and blur, the Window background setting and
sharp gaps, several windows, `renux --toggle`, start hidden, focus follows the mouse, trackpad tab
swipes, window buttons, the launcher badge, resizing the sidebar, dragging a minimized pane's chip
to an edge, colors from the GTK theme, the Nix package, the panel for this computer's own Rex
server, showing a pairing QR code (Compy scans one), and finding Rex hosts through the local
Tailscale client.

## 5. Compy has, Renux doesn't

Agent chat for Claude Code, Codex and Pi; panes saved to read offline; background alerts with
reply; the widget and the Quick Settings tile; the share sheet; the key bar and its editor; the
biometric lock and screenshot blocking; pinch to size a pane's text; sharing a picture of a pane;
tap to move the cursor; a zoomed mode that shows one pane at a time, with a two-finger swipe to
the pane beside it and a map of the layout in the corner.

## 6. The same in both

Host names and icons, questions from Rex actions, new panes in the folder they came from, a
window's own label over its pane's title, keeping awake while an agent works (Compy keeps the
screen on), keyboard shortcuts from the host's config with sequences and modes, copy mode,
muting a tab, port forwarding, SSH hosts, downloading folders and large files, agent board with
the same rules, Kitty graphics, mouse reporting, OSC 52 copy, prompt jumps and
Copy Output, find, per-pane text size, the multi-line paste check, readable text contrast,
floating, minimized and detached panes, the tight layout, drag to move, swap and resize, host
import, and uploads of several files (Rex API 11).
