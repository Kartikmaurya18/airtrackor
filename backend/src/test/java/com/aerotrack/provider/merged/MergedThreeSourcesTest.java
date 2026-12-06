package com.aerotrack.provider.merged;

import com.aerotrack.model.PositionReport;
import com.aerotrack.provider.ProviderException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** adsb.fi first, adsb.lol and OpenSky after it: each fills only what the ones before left empty. */
class MergedThreeSourcesTest {

    private final MergedProviderTest.ManualClock clock = new MergedProviderTest.ManualClock();

    private static MergedProvider.Secondary second(String name, MergedProvider.Fetch fetch, Duration interval) {
        return new MergedProvider.Secondary(name, "aerotrack." + name + ".poll-interval", fetch, interval,
                Duration.ofMinutes(3), Duration.ofSeconds(15));
    }

    private PositionReport at(String hex, String source, Instant t) {
        return MergedProviderTest.report(hex, source, t);
    }

    @Test
    void eachLaterSourceOnlyFillsWhatTheEarlierOnesLeftEmpty() throws Exception {
        Instant now = clock.now;
        var provider = new MergedProvider(
                () -> List.of(at("aaaaaa", "adsb.fi", now)),
                Duration.ofSeconds(5), clock, List.of(
                        second("adsb.lol", () -> List.of(at("aaaaaa", "adsb.lol", now), at("bbbbbb", "adsb.lol", now)), Duration.ofMinutes(3)),
                        second("OpenSky", () -> List.of(at("aaaaaa", "OpenSky", now), at("bbbbbb", "OpenSky", now),
                                at("cccccc", "OpenSky", now)), Duration.ofMinutes(8))));

        // aaaaaa is adsb.fi's; bbbbbb only adsb.lol could add (OpenSky's copy is not used); cccccc only OpenSky knows.
        assertThat(MergedProviderTest.describe(provider.poll()))
                .containsExactlyInAnyOrder("aaaaaa:adsb.fi", "bbbbbb:adsb.lol", "cccccc:OpenSky");
    }

    @Test
    void everySourceIsAskedOnItsOwnSchedule() throws Exception {
        int[] calls = {0, 0, 0};
        var provider = new MergedProvider(() -> { calls[0]++; return List.of(); }, Duration.ofSeconds(5), clock, List.of(
                second("adsb.lol", () -> { calls[1]++; return List.of(); }, Duration.ofMinutes(3)),
                second("OpenSky", () -> { calls[2]++; return List.of(); }, Duration.ofMinutes(8))));
        for (int i = 0; i < 12 * 17; i++) { // seventeen minutes of 5-second polls
            provider.poll();
            clock.now = clock.now.plusSeconds(5);
        }
        assertThat(calls[0]).isEqualTo(12 * 17);
        assertThat(calls[1]).isEqualTo(6);  // minutes 0, 3, 6, 9, 12, 15
        assertThat(calls[2]).isEqualTo(3);  // minutes 0, 8, 16
    }

    @Test
    void oneFailingSourceChangesNothingForTheOthers() throws Exception {
        Instant now = clock.now;
        int[] openSky = {0};
        var provider = new MergedProvider(() -> List.of(at("aaaaaa", "adsb.fi", now)), Duration.ofSeconds(5), clock, List.of(
                second("adsb.lol", () -> { throw new ProviderException("HTTP 429", new RuntimeException(), Duration.ofHours(1)); }, Duration.ofMinutes(3)),
                second("OpenSky", () -> { openSky[0]++; return List.of(at("cccccc", "OpenSky", now)); }, Duration.ofMinutes(8))));

        assertThat(MergedProviderTest.describe(provider.poll())).containsExactlyInAnyOrder("aaaaaa:adsb.fi", "cccccc:OpenSky");
        assertThat(openSky[0]).isEqualTo(1);
    }

    @Test
    void theNameAndCreditNameEverySourceInUse() {
        var provider = new MergedProvider(List::of, Duration.ofSeconds(5), clock, List.of(
                second("adsb.lol", List::of, Duration.ofMinutes(3)), second("OpenSky", List::of, Duration.ofMinutes(8))));
        assertThat(provider.id()).isEqualTo("adsb.fi+adsb.lol+opensky");
        assertThat(provider.info().attribution()).contains("adsb.fi").contains("adsb.lol").contains("OpenSky Network");
        assertThat(provider.info().synthetic()).isFalse();
        assertThat(provider.info().usageNote()).contains("Personal, non-commercial");
    }
}
