package com.trendvane;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

@IntegrationTest
class TrendvaneApplicationTests {

    @Test
    void contextLoads() {
    }

    @Test
    void moduleBoundariesAreRespected() {
        ApplicationModules.of(TrendvaneApplication.class).verify();
    }
}
