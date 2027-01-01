package com.trendvane.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

class SwingsLevelsTest {

    @Test
    void detectsConfirmedFractalSwingsOnly() {
        //            0  1  2  3  4  5  6  7  8
        double[] h = {1, 2, 5, 2, 1, 2, 3, 4, 9};
        double[] l = {0.5, 1, 4, 1, 0.2, 1, 2, 3, 8};
        List<Swings.Swing> s = Swings.detect(h, l, 2);
        assertThat(s).extracting(Swings.Swing::index, Swings.Swing::type)
            .containsExactly(org.assertj.core.groups.Tuple.tuple(2, Swings.Type.HIGH),
                org.assertj.core.groups.Tuple.tuple(4, Swings.Type.LOW));
        // the spike at index 8 is unconfirmed (no bars to its right): no look-ahead
        assertThat(s).noneMatch(x -> x.index() == 8);
    }

    @Test
    void flatTopYieldsASingleSwing() {
        double[] h = {1, 3, 3, 1, 0.5};
        double[] l = {0.5, 2, 2, 0.5, 0.2};
        assertThat(Swings.detect(h, l, 1)).filteredOn(x -> x.type() == Swings.Type.HIGH).hasSize(1);
    }

    @Test
    void clustersNearbySwingsIntoLevelsAroundPrice() {
        List<Swings.Swing> swings = List.of(
            new Swings.Swing(1, 100.0, Swings.Type.LOW), new Swings.Swing(5, 100.2, Swings.Type.LOW),
            new Swings.Swing(9, 105.0, Swings.Type.HIGH), new Swings.Swing(12, 110.0, Swings.Type.HIGH),
            new Swings.Swing(15, 95.0, Swings.Type.LOW));
        Levels.SupportResistance sr = Levels.around(swings, 103, 0.5, 3);
        assertThat(sr.supports().getFirst().price()).isCloseTo(100.1, within(1e-9));
        assertThat(sr.supports().getFirst().touches()).isEqualTo(2);
        assertThat(sr.supports().getFirst().low()).isEqualTo(100.0); // the zone spans the clustered swings
        assertThat(sr.supports().getFirst().high()).isEqualTo(100.2);
        assertThat(sr.resistances().getFirst().low()).isEqualTo(105.0); // one swing: a zone of zero height
        assertThat(sr.supports()).extracting(Levels.Level::price).containsExactly(100.1, 95.0);
        assertThat(sr.resistances()).extracting(Levels.Level::price).containsExactly(105.0, 110.0);
    }
}
