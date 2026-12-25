package dev.compy.ui.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandIconsTest {
    @Test fun splitsPointTheirWay() {
        assertEquals(CommandIcon.SplitSide, CommandIcons.kind("Split right"))
        assertEquals(CommandIcon.SplitSide, CommandIcons.kind("Split left"))
        assertEquals(CommandIcon.SplitDown, CommandIcons.kind("Split down"))
        assertEquals(CommandIcon.SplitDown, CommandIcons.kind("Split up"))
    }

    @Test fun closingAPortForwardIsAboutPorts() {
        assertEquals(CommandIcon.Ports, CommandIcons.kind("Close port forward…"))
        assertEquals(CommandIcon.Close, CommandIcons.kind("Close pane"))
    }

    @Test fun caseDoesNotMatter() {
        assertEquals(CommandIcon.Copy, CommandIcons.kind("Copy pane id"))
        assertEquals(CommandIcon.Copy, CommandIcons.kind("copy last command's output"))
    }

    @Test fun muteAndUnmuteDiffer() {
        assertEquals(CommandIcon.Mute, CommandIcons.kind("Mute this window"))
        assertEquals(CommandIcon.Unmute, CommandIcons.kind("Unmute this window"))
    }

    @Test fun zoomBothWays() {
        assertEquals(CommandIcon.Zoom, CommandIcons.kind("Zoom pane"))
        assertEquals(CommandIcon.Zoom, CommandIcons.kind("Show all panes"))
    }

    @Test fun textSizeAnywhereInTheTitle() {
        assertEquals(CommandIcon.TextSize, CommandIcons.kind("Reset this pane's text size"))
    }

    @Test fun noObviousPictureGivesNone() {
        assertNull(CommandIcons.kind("Set up prompt jumps and copying output"))
        assertNull(CommandIcons.kind("Move pane to build"))
        assertNull(CommandIcons.kind(""))
    }
}
