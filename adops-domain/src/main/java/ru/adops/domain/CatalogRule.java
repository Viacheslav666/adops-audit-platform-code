package ru.adops.domain;

public record CatalogRule(String id, String section, String title, String level, String cadence,
                          String source, Mode mode, Readiness readiness, String why, String method,
                          String api, String apiDoc, String checkDoc, String example) {
    public enum Mode { AUTO, PARTIAL, MANUAL, UNCLASSIFIED }
    public enum Readiness { UNIMPLEMENTED }
    public CatalogRule {
        required(id, "id");
        if (!id.matches("^[MFSNAX]-[A-Z]?[0-9]+[a-z]?$")) throw new IllegalArgumentException("Invalid parent ID");
        required(section, "section"); required(title, "title");
        required(source, "source"); required(example, "example");
        for (String v : new String[]{level,cadence,why,method,api,apiDoc,checkDoc})
            if (v == null) throw new IllegalArgumentException("Nullable text field");
        java.util.Objects.requireNonNull(mode, "mode");
        java.util.Objects.requireNonNull(readiness, "readiness");
    }
    private static void required(String v, String field) {
        if (v == null || v.isBlank()) throw new IllegalArgumentException("Required rule field: " + field);
    }
}
