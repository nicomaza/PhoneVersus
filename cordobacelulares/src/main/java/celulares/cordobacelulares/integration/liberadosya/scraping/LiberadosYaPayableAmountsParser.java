package celulares.cordobacelulares.integration.liberadosya.scraping;

import celulares.cordobacelulares.integration.liberadosya.exception.LiberadosYaIntegrationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LiberadosYaPayableAmountsParser {

    private static final String VARIABLE = "lyPayableAmounts";

    private final ObjectMapper objectMapper;

    public LiberadosYaPayableAmountsParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public PayableAmounts parse(String script) {
        String json = assignedObject(script, VARIABLE);
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isObject() || root.isEmpty()) {
                throw unsupported(VARIABLE + " no es un objeto con importes");
            }
            Map<String, Map<String, Amounts>> currencies = new LinkedHashMap<>();
            root.fields().forEachRemaining(currencyEntry -> {
                String currency = currencyEntry.getKey().trim().toUpperCase(Locale.ROOT);
                JsonNode values = currencyEntry.getValue();
                if (currency.isBlank() || !values.isObject()) {
                    throw unsupported("Moneda invalida en " + VARIABLE);
                }
                Map<String, Amounts> byActivePrice = new LinkedHashMap<>();
                values.fields().forEachRemaining(amountEntry -> {
                    String activePrice = normalizeKey(amountEntry.getKey());
                    JsonNode amounts = amountEntry.getValue();
                    if (!amounts.isArray() || amounts.size() != 5) {
                        throw unsupported("Importes invalidos para " + currency + " " + activePrice);
                    }
                    BigDecimal[] parsed = new BigDecimal[5];
                    for (int index = 0; index < parsed.length; index++) {
                        JsonNode value = amounts.get(index);
                        if (!value.isNumber() || value.decimalValue().signum() < 0) {
                            throw unsupported("Importe invalido para " + currency + " " + activePrice);
                        }
                        parsed[index] = value.decimalValue();
                    }
                    Amounts previous = byActivePrice.put(activePrice, new Amounts(
                            parsed[0], parsed[1], parsed[2], parsed[3], parsed[4]
                    ));
                    if (previous != null) {
                        throw unsupported("Precio activo duplicado para " + currency + " " + activePrice);
                    }
                });
                Map<String, Amounts> previous = currencies.put(currency, Map.copyOf(byActivePrice));
                if (previous != null) {
                    throw unsupported("Moneda duplicada en " + VARIABLE + ": " + currency);
                }
            });
            return new PayableAmounts(Map.copyOf(currencies));
        } catch (JsonProcessingException ex) {
            throw new LiberadosYaIntegrationException(VARIABLE + " no contiene JSON valido", ex);
        }
    }

    private String assignedObject(String script, String variable) {
        String source = script == null ? "" : script;
        Matcher assignment = Pattern.compile("\\bconst\\s+" + Pattern.quote(variable) + "\\s*=").matcher(source);
        if (!assignment.find()) {
            throw unsupported("No se pudo interpretar " + variable);
        }
        int start = assignment.end();
        while (start < source.length() && Character.isWhitespace(source.charAt(start))) {
            start++;
        }
        if (start >= source.length() || source.charAt(start) != '{') {
            throw unsupported("No se pudo interpretar " + variable);
        }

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
            if (current == '\'' || current == '"') {
                inString = true;
                quote = current;
            } else if (current == '{') {
                depth++;
            } else if (current == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(start, index + 1);
                }
            }
        }
        throw unsupported(variable + " esta incompleto");
    }

    private static String normalizeKey(String value) {
        try {
            BigDecimal number = new BigDecimal(value);
            if (number.signum() < 0) {
                throw unsupported("Clave de precio negativa en " + VARIABLE);
            }
            return normalizedNumber(number);
        } catch (NumberFormatException ex) {
            throw unsupported("Clave de precio invalida en " + VARIABLE);
        }
    }

    private static String normalizedNumber(BigDecimal value) {
        BigDecimal normalized = value.stripTrailingZeros();
        return normalized.signum() == 0 ? "0" : normalized.toPlainString();
    }

    private static LiberadosYaIntegrationException unsupported(String message) {
        return new LiberadosYaIntegrationException(message);
    }

    public record PayableAmounts(Map<String, Map<String, Amounts>> values) {

        public Amounts find(String currency, BigDecimal activePrice) {
            if (currency == null || activePrice == null) {
                return null;
            }
            Map<String, Amounts> byActivePrice = values.get(currency.trim().toUpperCase(Locale.ROOT));
            return byActivePrice == null ? null : byActivePrice.get(normalizedNumber(activePrice));
        }
    }

    public record Amounts(
            BigDecimal cashArs,
            BigDecimal dollarGeneral,
            BigDecimal dollarNet7Net10,
            BigDecimal usdtGeneral,
            BigDecimal usdtNet7Net10
    ) {
    }
}
