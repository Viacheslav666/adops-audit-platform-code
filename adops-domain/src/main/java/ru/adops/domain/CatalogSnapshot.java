package ru.adops.domain;

import java.util.List;
import java.util.HashSet;
import java.util.EnumMap;

public record CatalogSnapshot(String version, List<CatalogRule> rules) {
    public static final String BASELINE = "2026-12-23-v1";
    public CatalogSnapshot {
        if (!BASELINE.equals(version)) throw new IllegalArgumentException("Unknown S0 baseline version");
        rules = List.copyOf(rules);
        if (rules.size() != 184) throw new IllegalArgumentException("Expected 184 rules, found " + rules.size());
        var ids = new HashSet<String>();
        var modes = new EnumMap<CatalogRule.Mode,Integer>(CatalogRule.Mode.class);
        for (var rule : rules) {
            if (!ids.add(rule.id())) throw new IllegalArgumentException("Duplicate rule: " + rule.id());
            modes.merge(rule.mode(),1,Integer::sum);
        }
        if (modes.getOrDefault(CatalogRule.Mode.AUTO,0)!=55 ||
            modes.getOrDefault(CatalogRule.Mode.PARTIAL,0)!=112 ||
            modes.getOrDefault(CatalogRule.Mode.MANUAL,0)!=1 ||
            modes.getOrDefault(CatalogRule.Mode.UNCLASSIFIED,0)!=16)
            throw new IllegalArgumentException("Unexpected rule mode counts: " + modes);
    }
}
