package com.wirecheck.qa.utils;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads fixed-width records using the positions in a COBOL copybook. It supports the subset that WIRESETL.cpy
 * uses: 01 records, 05 fields with X, 9, and V pictures, FILLER, and one 88 value that identifies the record.
 * Anything else is refused, so an unsupported clause cannot shift the fields that follow it.
 */
public final class Copybook {
    private static final Pattern RECORD = Pattern.compile("01 ([A-Z0-9-]+)");
    private static final Pattern FIELD = Pattern.compile("05 ([A-Z0-9-]+) PIC ([X9V()0-9]+)");
    private static final Pattern CONDITION = Pattern.compile("88 [A-Z0-9-]+ VALUE '([^']+)'");
    private static final Pattern REPEAT = Pattern.compile("([X9])\\(([0-9]+)\\)");
    private final List<Layout> layouts = new ArrayList<>();

    private Copybook(String source) {
        // Columns 1 to 6 are reserved, column 7 marks a comment, and text after column 72 is ignored.
        String code = source.lines().filter(line -> line.length() > 7 && line.charAt(6) != '*')
                .map(line -> line.substring(7, Math.min(line.length(), 72))).reduce("", (left, right) -> left + " " + right);
        for (String sentence : code.split("\\.")) {
            String clause = sentence.strip().replaceAll("\\s+", " ");
            Matcher match;
            if (clause.isEmpty()) {
                continue;
            }
            if ((match = RECORD.matcher(clause)).matches()) {
                layouts.add(new Layout(match.group(1)));
            } else if (!layouts.isEmpty() && (match = FIELD.matcher(clause)).matches()) {
                layouts.getLast().add(match.group(1), match.group(2));
            } else if (!layouts.isEmpty() && (match = CONDITION.matcher(clause)).matches()) {
                layouts.getLast().identifyBy(match.group(1));
            } else {
                throw new IllegalArgumentException("Unsupported copybook clause: " + clause);
            }
        }
        if (layouts.isEmpty() || layouts.stream().anyMatch(layout -> layout.identifier == null || layout.length != recordLength())) {
            throw new IllegalArgumentException("Every record needs an 88 value and the same length.");
        }
    }

    public static Copybook load(String resource) {
        try (InputStream input = Copybook.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalArgumentException("Copybook not found: " + resource);
            }
            return new Copybook(new String(input.readAllBytes(), StandardCharsets.US_ASCII));
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot read " + resource, exception);
        }
    }

    public static Copybook parse(String source) {
        return new Copybook(source);
    }

    public int recordLength() {
        return layouts.getFirst().length;
    }

    /** Splits one record and checks that every character is valid for its field. */
    public Row read(String line) {
        if (line.length() != recordLength()) {
            throw new IllegalArgumentException("Record length is " + line.length() + ", expected " + recordLength() + ".");
        }
        Layout layout = layouts.stream()
                .filter(candidate -> line.startsWith(candidate.identifier, candidate.identifierStart)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown record type in: " + line.substring(0, 10)));
        Map<String, String> values = new LinkedHashMap<>();
        for (Field field : layout.fields) {
            String value = line.substring(field.start, field.start + field.length);
            String valid = field.numeric ? "[0-9]+" : field.name.equals("FILLER") ? " +" : " +|[!-~][ -~]*";
            if (!value.matches(valid)) {
                throw new IllegalArgumentException("%s at position %d has an invalid value: [%s]"
                        .formatted(field.name, field.start + 1, value));
            }
            values.put(field.name, value);
        }
        return new Row(layout, values);
    }

    public static final class Row {
        private final Layout layout;
        private final Map<String, String> values;

        private Row(Layout layout, Map<String, String> values) {
            this.layout = layout;
            this.values = values;
        }

        public String record() {
            return layout.name;
        }

        /** The field without its space padding. */
        public String text(String name) {
            return value(name).stripTrailing();
        }

        /** The number with its implied decimal point applied. */
        public BigDecimal number(String name) {
            Field field = layout.fields.stream().filter(candidate -> candidate.name.equals(name)).findFirst().orElseThrow();
            return new BigDecimal(new BigInteger(value(name)), field.decimals);
        }

        private String value(String name) {
            String value = values.get(name);
            if (value == null || name.equals("FILLER")) {
                throw new IllegalArgumentException(layout.name + " has no field " + name);
            }
            return value;
        }
    }

    private static final class Layout {
        private final String name;
        private final List<Field> fields = new ArrayList<>();
        private int length;
        private String identifier;
        private int identifierStart;

        private Layout(String name) {
            this.name = name;
        }

        private void add(String field, String picture) {
            String expanded = REPEAT.matcher(picture).replaceAll(match -> match.group(1).repeat(Integer.parseInt(match.group(2))));
            if (!expanded.matches("X+|9+(V9+)?")) {
                throw new IllegalArgumentException("Unsupported picture for " + field + ": " + picture);
            }
            int point = expanded.indexOf('V');
            int size = expanded.length() - (point < 0 ? 0 : 1);
            fields.add(new Field(field, length, size, expanded.startsWith("9"), point < 0 ? 0 : size - point));
            length += size;
        }

        private void identifyBy(String value) {
            if (fields.isEmpty() || identifier != null || value.length() != fields.getLast().length) {
                throw new IllegalArgumentException(name + " needs exactly one 88 value that fills its field.");
            }
            identifier = value;
            identifierStart = fields.getLast().start;
        }
    }

    private record Field(String name, int start, int length, boolean numeric, int decimals) {}
}
