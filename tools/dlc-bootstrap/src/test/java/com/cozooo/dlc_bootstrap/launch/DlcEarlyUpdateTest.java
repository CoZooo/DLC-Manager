package com.cozooo.dlc_bootstrap.launch;

import java.io.IOException;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class DlcEarlyUpdateTest {
    private final DlcEarlyI18n chinese = new DlcEarlyI18n(Locale.CHINA);

    @Test void onlyOptionalUpdatesTimeOut() {
        assertTrue(new DlcEarlyDialog("DLC", "Update", "?", "1", "2", "Skip", "Continue", false).timed());
        assertFalse(new DlcEarlyDialog("DLC", "Update", "?", "1", "2", "Exit", "Continue", true).timed());
        assertFalse(new DlcEarlyDialog("DLC", "Failure", "Error", "", "", "", "Close", false).timed());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void continueAllowsDownload(boolean forced) {
        assertTrue(DlcEarlyUpdate.confirm(forced, chinese, (title, question, decline, proceed) -> {
            assertEquals(forced ? "更新后才能启动游戏，是否继续？" : "是否下载更新？", question);
            assertEquals(forced ? "退出" : "跳过", decline);
            assertEquals("继续", proceed);
            return true;
        }));
    }

    @Test void declineSkipsAutomaticUpdateButExitsForcedUpdate() {
        var english = new DlcEarlyI18n(Locale.ENGLISH);
        assertFalse(DlcEarlyUpdate.confirm(false, english, (title, question, decline, proceed) -> {
            assertEquals("Skip", decline);
            assertEquals("Continue", proceed);
            return false;
        }));
        assertThrows(DlcEarlyUpdate.ExitRequested.class, () ->
            DlcEarlyUpdate.confirm(true, english, (title, question, decline, proceed) -> {
                assertEquals("Exit", decline);
                return false;
            }));
    }

    @Test void unavailableDialogDoesNotGrantPermission() {
        DlcEarlyUpdate.Dialog unavailable = (title, question, decline, proceed) -> { throw new IOException(); };
        assertFalse(DlcEarlyUpdate.confirm(false, chinese, unavailable));
        assertThrows(IllegalStateException.class, () -> DlcEarlyUpdate.confirm(true, chinese, unavailable));
    }

    @Test void interruptionIsPreservedForInstallerCancellation() {
        try {
            assertFalse(DlcEarlyUpdate.confirm(true, chinese, (title, question, decline, proceed) -> {
                throw new InterruptedException();
            }));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
