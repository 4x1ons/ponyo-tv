package com.github.catvod.crawler.js;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class DrpySRuntimeFilterTest {
    @Test
    public void renderFilterReplacesSelectedKeysAndDefaultsRemaining() {
        String tpl = "/show/{{fyclass}}-{{fl.area or 'all'}}--{{fl.by or 'time'}}-----{{fl.year}}";
        Map<String, String> fl = new HashMap<>();
        fl.put("area", "china");
        fl.put("year", "2026");
        assertEquals(
                "/show/1-china--time-----2026",
                DrpySRuntime.renderFilter(tpl, "1", fl)
        );
    }

    @Test
    public void renderFilterFallsBackToDefaultsWhenEmpty() {
        String tpl = "/show/{{fyclass}}-{{fl.area or 'all'}}--{{fl.year}}";
        assertEquals(
                "/show/2-all--",
                DrpySRuntime.renderFilter(tpl, "2", null)
        );
    }
}
