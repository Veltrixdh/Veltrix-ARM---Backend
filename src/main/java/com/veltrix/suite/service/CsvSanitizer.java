package com.veltrix.suite.service;

/**
 * Escapes CSV cells against spreadsheet formula injection (=, +, -, @, tab, CR) (REP-02-CA01).
 */
public final class CsvSanitizer {
    private CsvSanitizer() {}

    public static String cell(Object raw) {
        if (raw == null) return "";
        String value = String.valueOf(raw);
        if (!value.isEmpty()) {
            char first = value.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                value = "'" + value;
            }
        }
        String escaped = value.replace("\"", "\"\"");
        if (escaped.contains(",") || escaped.contains("\"") || escaped.contains("\n") || escaped.contains("\r")) {
            return "\"" + escaped + "\"";
        }
        return escaped;
    }
}
