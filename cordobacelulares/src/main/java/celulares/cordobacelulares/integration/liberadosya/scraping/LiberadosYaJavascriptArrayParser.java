package celulares.cordobacelulares.integration.liberadosya.scraping;

import celulares.cordobacelulares.integration.liberadosya.exception.LiberadosYaIntegrationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LiberadosYaJavascriptArrayParser {

    private LiberadosYaJavascriptArrayParser() {
    }

    public static JsonNode assignedArray(ObjectMapper objectMapper, String script, String variable) {
        String source = script == null ? "" : script;
        Matcher assignment = Pattern.compile("\\bwindow\\." + Pattern.quote(variable) + "\\s*=").matcher(source);
        if (!assignment.find()) {
            throw unsupported("No se pudo interpretar window." + variable);
        }
        int start = skipWhitespace(source, assignment.end());
        if (start >= source.length()) {
            throw unsupported("No se pudo interpretar window." + variable);
        }
        if (source.charAt(start) == '[') {
            return jsonArray(objectMapper, balancedArray(source, start, variable), variable);
        }
        if (source.charAt(start) == '(') {
            return compressedArray(objectMapper, source, start, variable);
        }
        throw unsupported("No se pudo interpretar window." + variable);
    }

    private static JsonNode compressedArray(ObjectMapper objectMapper, String source, int start, String variable) {
        Cursor cursor = new Cursor(source, start, variable);
        cursor.expect('(');
        cursor.expectWord("function");
        cursor.expect('(');
        cursor.expectWord("s");
        cursor.expect(')');
        cursor.expect('{');
        cursor.expectWord("return");

        int valuesStart = cursor.position();
        if (valuesStart >= source.length() || source.charAt(valuesStart) != '[') {
            throw unsupported("window." + variable + " comprimido no retorna un arreglo");
        }
        String encodedValues = balancedArray(source, valuesStart, variable);
        cursor.position(valuesStart + encodedValues.length());
        cursor.optional(';');
        cursor.expect('}');
        cursor.expect(')');
        cursor.expect('(');

        int dictionaryStart = cursor.position();
        if (dictionaryStart >= source.length() || source.charAt(dictionaryStart) != '[') {
            throw unsupported("window." + variable + " comprimido no contiene un diccionario");
        }
        String dictionaryJson = balancedArray(source, dictionaryStart, variable);
        List<String> dictionary = dictionary(objectMapper, dictionaryJson, variable);
        cursor.position(dictionaryStart + dictionaryJson.length());
        cursor.expect(')');
        cursor.optional(';');

        String resolvedJson = resolveDictionaryReferences(objectMapper, encodedValues, dictionary, variable);
        return jsonArray(objectMapper, resolvedJson, variable);
    }

    private static List<String> dictionary(ObjectMapper objectMapper, String json, String variable) {
        JsonNode node = jsonArray(objectMapper, json, variable);
        List<String> dictionary = new ArrayList<>(node.size());
        for (int index = 0; index < node.size(); index++) {
            JsonNode value = node.get(index);
            if (!value.isTextual()) {
                throw unsupported("Diccionario de window." + variable + " invalido en el indice " + index);
            }
            dictionary.add(value.textValue());
        }
        return List.copyOf(dictionary);
    }

    private static String resolveDictionaryReferences(
            ObjectMapper objectMapper,
            String encodedValues,
            List<String> dictionary,
            String variable
    ) {
        StringBuilder resolved = new StringBuilder(encodedValues.length());
        boolean inString = false;
        boolean escaped = false;
        char quote = 0;
        for (int index = 0; index < encodedValues.length(); index++) {
            char current = encodedValues.charAt(index);
            if (inString) {
                resolved.append(current);
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == quote) {
                    inString = false;
                }
                continue;
            }
            if (current == '"' || current == '\'') {
                inString = true;
                quote = current;
                resolved.append(current);
                continue;
            }
            if (current != 's') {
                resolved.append(current);
                continue;
            }

            int referenceStart = index;
            int cursor = skipWhitespace(encodedValues, index + 1);
            if (cursor >= encodedValues.length() || encodedValues.charAt(cursor) != '[') {
                resolved.append(current);
                continue;
            }
            cursor = skipWhitespace(encodedValues, cursor + 1);
            int digitsStart = cursor;
            while (cursor < encodedValues.length() && Character.isDigit(encodedValues.charAt(cursor))) {
                cursor++;
            }
            if (digitsStart == cursor) {
                throw unsupported("Referencia de diccionario invalida en window." + variable);
            }
            int digitsEnd = cursor;
            cursor = skipWhitespace(encodedValues, cursor);
            if (cursor >= encodedValues.length() || encodedValues.charAt(cursor) != ']') {
                throw unsupported("Referencia de diccionario invalida en window." + variable);
            }
            int dictionaryIndex;
            try {
                dictionaryIndex = Integer.parseInt(encodedValues.substring(digitsStart, digitsEnd));
            } catch (NumberFormatException ex) {
                throw unsupported("Indice de diccionario invalido en window." + variable);
            }
            if (dictionaryIndex < 0 || dictionaryIndex >= dictionary.size()) {
                throw unsupported("Indice de diccionario fuera de rango en window." + variable + ": " + dictionaryIndex);
            }
            try {
                resolved.append(objectMapper.writeValueAsString(dictionary.get(dictionaryIndex)));
            } catch (JsonProcessingException ex) {
                throw new LiberadosYaIntegrationException("No se pudo resolver el diccionario de window." + variable, ex);
            }
            index = cursor;
            if (referenceStart == index) {
                throw unsupported("Referencia de diccionario invalida en window." + variable);
            }
        }
        return resolved.toString();
    }

    private static JsonNode jsonArray(ObjectMapper objectMapper, String json, String variable) {
        try {
            JsonNode value = objectMapper.readTree(json);
            if (value == null || !value.isArray()) {
                throw unsupported("window." + variable + " no es un arreglo");
            }
            return value;
        } catch (JsonProcessingException ex) {
            throw new LiberadosYaIntegrationException("window." + variable + " no contiene JSON valido", ex);
        }
    }

    private static String balancedArray(String source, int start, String variable) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        char quote = 0;
        for (int index = start; index < source.length(); index++) {
            char current = source.charAt(index);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == quote) {
                    inString = false;
                }
                continue;
            }
            if (current == '"' || current == '\'') {
                inString = true;
                quote = current;
            } else if (current == '[') {
                depth++;
            } else if (current == ']') {
                depth--;
                if (depth == 0) {
                    return source.substring(start, index + 1);
                }
                if (depth < 0) {
                    break;
                }
            }
        }
        throw unsupported("window." + variable + " esta incompleto");
    }

    private static int skipWhitespace(String source, int position) {
        int cursor = position;
        while (cursor < source.length() && Character.isWhitespace(source.charAt(cursor))) {
            cursor++;
        }
        return cursor;
    }

    private static LiberadosYaIntegrationException unsupported(String message) {
        return new LiberadosYaIntegrationException(message);
    }

    private static final class Cursor {

        private final String source;
        private final String variable;
        private int position;

        private Cursor(String source, int position, String variable) {
            this.source = source;
            this.variable = variable;
            this.position = position;
        }

        private int position() {
            position = skipWhitespace(source, position);
            return position;
        }

        private void position(int position) {
            this.position = position;
        }

        private void expect(char expected) {
            position = skipWhitespace(source, position);
            if (position >= source.length() || source.charAt(position) != expected) {
                throw unsupported("Formato comprimido invalido para window." + variable);
            }
            position++;
        }

        private void expectWord(String expected) {
            position = skipWhitespace(source, position);
            int end = position + expected.length();
            if (end > source.length() || !source.regionMatches(position, expected, 0, expected.length())
                    || (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end)))) {
                throw unsupported("Formato comprimido invalido para window." + variable);
            }
            position = end;
        }

        private void optional(char expected) {
            position = skipWhitespace(source, position);
            if (position < source.length() && source.charAt(position) == expected) {
                position++;
            }
        }
    }
}
