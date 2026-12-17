package dev.compy.ui.palette

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.HorizontalSplit
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowDown
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowUp
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.ui.graphics.vector.ImageVector

/** The kinds of command that have a picture everyone reads the same way. */
internal enum class CommandIcon { Find, Copy, PromptUp, PromptDown, Compose, Look, Save, Share, TextSize, SplitSide, SplitDown, Zoom, Close, Float, Detached, Ports, NewWindow, Windows, Arrange, OpenFile, InsertPath, Folder, GoTo, Undo, Rename, Mute, Unmute }

/**
 * Picks a command's icon from its title, so the palette's rows are quicker to scan. Only titles
 * with an obvious picture get one; the rest keep an empty space, so every title starts in line.
 * Read from the title because the commands themselves are listed elsewhere, and new ones are added
 * there often.
 */
internal object CommandIcons {
    fun kind(title: String): CommandIcon? {
        val t = title.lowercase()
        return when {
            t.startsWith("find") -> CommandIcon.Find
            t.startsWith("copy") -> CommandIcon.Copy
            t.startsWith("jump to previous") -> CommandIcon.PromptUp
            t.startsWith("jump to next") -> CommandIcon.PromptDown
            t.startsWith("compose") -> CommandIcon.Compose
            t.startsWith("quick look") -> CommandIcon.Look
            t.startsWith("save ") -> CommandIcon.Save
            t.startsWith("share") -> CommandIcon.Share
            t.contains("text size") -> CommandIcon.TextSize
            t.startsWith("split right") || t.startsWith("split left") || t.startsWith("split best") -> CommandIcon.SplitSide
            t.startsWith("split down") || t.startsWith("split up") -> CommandIcon.SplitDown
            t.startsWith("zoom") || t.startsWith("show all panes") -> CommandIcon.Zoom
            t.startsWith("close port") -> CommandIcon.Ports
            t.startsWith("close") -> CommandIcon.Close
            t.contains("floating") || t.startsWith("float") -> CommandIcon.Float
            t.startsWith("detached") -> CommandIcon.Detached
            t.startsWith("forward port") -> CommandIcon.Ports
            t.startsWith("new window") -> CommandIcon.NewWindow
            t.startsWith("all windows") -> CommandIcon.Windows
            t.startsWith("arrange") || t.startsWith("balance") -> CommandIcon.Arrange
            t.startsWith("open file") -> CommandIcon.OpenFile
            t.startsWith("insert path") -> CommandIcon.InsertPath
            t.startsWith("go to directory") -> CommandIcon.Folder
            t.startsWith("go to anything") -> CommandIcon.GoTo
            t.startsWith("undo") -> CommandIcon.Undo
            t.startsWith("rename") -> CommandIcon.Rename
            t.startsWith("mute") -> CommandIcon.Mute
            t.startsWith("unmute") -> CommandIcon.Unmute
            else -> null
        }
    }

    fun vector(kind: CommandIcon): ImageVector = when (kind) {
        CommandIcon.Find -> Icons.Rounded.Search
        CommandIcon.Copy -> Icons.Rounded.ContentCopy
        CommandIcon.PromptUp -> Icons.Rounded.KeyboardDoubleArrowUp
        CommandIcon.PromptDown -> Icons.Rounded.KeyboardDoubleArrowDown
        CommandIcon.Compose -> Icons.Rounded.EditNote
        CommandIcon.Look -> Icons.Rounded.Visibility
        CommandIcon.Save -> Icons.Rounded.BookmarkAdd
        CommandIcon.Share -> Icons.Rounded.Share
        CommandIcon.TextSize -> Icons.Rounded.FormatSize
        CommandIcon.SplitSide -> Icons.Rounded.VerticalSplit
        CommandIcon.SplitDown -> Icons.Rounded.HorizontalSplit
        CommandIcon.Zoom -> Icons.Rounded.OpenInFull
        CommandIcon.Close -> Icons.Rounded.Close
        CommandIcon.Float -> Icons.Rounded.PictureInPicture
        CommandIcon.Detached -> Icons.Rounded.LinkOff
        CommandIcon.Ports -> Icons.Rounded.Lan
        CommandIcon.NewWindow -> Icons.Rounded.Add
        CommandIcon.Windows -> Icons.Rounded.GridView
        CommandIcon.Arrange -> Icons.Rounded.Dashboard
        CommandIcon.OpenFile -> Icons.Rounded.FileOpen
        CommandIcon.InsertPath -> Icons.AutoMirrored.Rounded.ShortText
        CommandIcon.Folder -> Icons.Rounded.FolderOpen
        CommandIcon.GoTo -> Icons.Rounded.NearMe
        CommandIcon.Undo -> Icons.AutoMirrored.Rounded.Undo
        CommandIcon.Rename -> Icons.Rounded.DriveFileRenameOutline
        CommandIcon.Mute -> Icons.Rounded.NotificationsOff
        CommandIcon.Unmute -> Icons.Rounded.Notifications
    }
}
