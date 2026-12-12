package Vystorm.vystorm_core.compat;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/**
 * Pins the title path checked in game on 2026-12-11 (Purpur 26.2/26.3, Paper 1.20.6): a Paper player gets the very
 * Title object once through its own Audience, never the legacy string path, also through the compat part.
 */
class PlatformCompatTitleTest {
    private static final Title TITLE = Title.title(Component.text("Bounty on your head"), Component.text("100"),
            Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(700)));

    @Test
    void givenPaperPlayerWhenShowingTitleThenItsAudienceGetsTheSameTitleOnce() {
        Player paper = mock(Player.class);
        PlatformCompat.showTitle(paper, TITLE);
        verify(paper, times(1)).showTitle(TITLE);
        verify(paper, never()).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void givenCompatPartWhenShowingTitleThenItDelegatesToTheSamePath() {
        Player paper = mock(Player.class);
        new CompatInterface() {}.platform().showTitle(paper, TITLE);
        verify(paper, times(1)).showTitle(TITLE);
        verify(paper, never()).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
    }
}
