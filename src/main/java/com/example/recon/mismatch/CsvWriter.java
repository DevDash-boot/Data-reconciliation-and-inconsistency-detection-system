package com.example.recon.mismatch;

import java.io.IOException;
import java.io.Writer;

/** 내보내기용 CSV 쓰기 (#81). 엑셀에서 한글이 깨지지 않도록 BOM 을 붙이고, 수식 주입을 막는다. */
final class CsvWriter {

    private final Writer out;

    CsvWriter(Writer out) throws IOException {
        this.out = out;
        out.write('\uFEFF');
    }

    void row(Object... values) throws IOException {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                out.write(',');
            }
            out.write(cell(values[i]));
        }
        out.write("\r\n");
    }

    /** 문자열만 수식 문자를 막는다. 서버가 만든 숫자(음수 차이 등)는 그대로 둔다. */
    static String cell(Object value) {
        if (value == null) {
            return "";
        }
        String s = value.toString();
        if (value instanceof String && !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
