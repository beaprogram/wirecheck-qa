package com.wirecheck.qa.utils;

import com.wirecheck.qa.utils.Copybook.Row;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** A parsed WIRESETL file: one header, the details, the returns, and one trailer. */
public record SettlementFile(Row header, List<Row> details, List<Row> returns, Row trailer) {
    public static final Copybook COPYBOOK = Copybook.load("/copybook/WIRESETL.cpy");

    public static SettlementFile parse(byte[] content) {
        // Latin-1 keeps one character per byte, so a multi-byte character cannot hide a wrong length.
        String file = new String(content, StandardCharsets.ISO_8859_1);
        int size = COPYBOOK.recordLength() + 1;
        if (file.length() % size != 0 || file.length() < 2 * size) {
            throw new IllegalArgumentException("The file has " + file.length() + " bytes, which is not a whole number of records.");
        }
        List<Row> rows = new ArrayList<>();
        for (int start = 0; start < file.length(); start += size) {
            if (file.charAt(start + size - 1) != '\n') {
                throw new IllegalArgumentException("Record " + (rows.size() + 1) + " does not end with a line feed.");
            }
            rows.add(COPYBOOK.read(file.substring(start, start + size - 1)));
        }
        int firstReturn = 1;
        while (rows.get(firstReturn).record().equals("WIRESETL-DETAIL") && firstReturn < rows.size() - 1) {
            firstReturn++;
        }
        for (int index = 0; index < rows.size(); index++) {
            String expected = index == 0 ? "WIRESETL-HEADER" : index == rows.size() - 1 ? "WIRESETL-TRAILER"
                    : index < firstReturn ? "WIRESETL-DETAIL" : "WIRESETL-RETURN";
            if (!rows.get(index).record().equals(expected)) {
                throw new IllegalArgumentException("Record " + (index + 1) + " is " + rows.get(index).record() + ", expected " + expected + ".");
            }
        }
        return new SettlementFile(rows.getFirst(), List.copyOf(rows.subList(1, firstReturn)),
                List.copyOf(rows.subList(firstReturn, rows.size() - 1)), rows.getLast());
    }
}
