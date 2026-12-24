import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcNumber;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcParseException;
import com.cozooo.dclanguage.DcSchemaCatalog;
import com.cozooo.dclanguage.DcValue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.util.Base64;
import java.util.StringJoiner;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class DcReader {
    public static void main(String[] args) throws IOException {
        var input = new BufferedReader(new InputStreamReader(System.in, UTF_8));
        var output = new PrintWriter(System.out, true, UTF_8);
        String line;
        while ((line = input.readLine()) != null) {
            try {
                String[] parts = line.split("\\t", -1);
                var document = DcDocuments.readText(decode(parts[0]));
                if (parts.length == 3) {
                    var catalog = DcSchemaCatalog.fromJson(decode(parts[1]));
                    var profile = catalog.select("", document.root(), decode(parts[2]));
                    var result = catalog.language(profile, document.root()).validate(document);
                    if (!result.valid()) {
                        var issue = result.issues().get(0);
                        throw new IllegalArgumentException(issue.path() + ": " + issue.message());
                    }
                } else if (parts.length != 1) {
                    throw new IllegalArgumentException("Expected a DC document or a document, schema and profile");
                }
                output.println(json(document.root()));
            } catch (DcParseException | IllegalArgumentException | IllegalStateException e) {
                output.println(json(DcValue.of(e.getMessage())));
            }
        }
    }

    private static String decode(String value) {
        return new String(Base64.getDecoder().decode(value), UTF_8);
    }

    private static String json(DcValue value) {
        if (value instanceof DcObject object) {
            var fields = new StringJoiner(",", "{", "}");
            object.entrySet().forEach(field -> fields.add(json(DcValue.of(field.getKey())) + ":" + json(field.getValue())));
            return fields.toString();
        }
        if (value instanceof DcArray array) {
            var items = new StringJoiner(",", "[", "]");
            array.forEach(item -> items.add(json(item)));
            return items.toString();
        }
        if (value instanceof DcNumber number) return number.asBigDecimal().toString();
        return DcDocuments.writeValue(value);
    }
}
