package celulares.cordobacelulares.integration.liberadosya.scraping;

import celulares.cordobacelulares.integration.liberadosya.exception.LiberadosYaIntegrationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LiberadosYaPayableAmountsParser {

    private static final String VARIABLE = "lyPayableAmounts";
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final BigDecimal LEGACY_TRANSFER_DENOMINATOR = new BigDecimal("98");
    private static final Pattern QUOTE_FUNCTION_PATTERN = Pattern.compile("function\\s+quote\\s*\\([^)]*\\)\\s*\\{");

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
            Structure[] detectedStructure = new Structure[1];
            root.fields().forEachRemaining(currencyEntry -> {
                String currency = currencyEntry.getKey().trim().toUpperCase(Locale.ROOT);
                JsonNode values = currencyEntry.getValue();
                if (!("ARS".equals(currency) || "USD".equals(currency)) || !values.isObject() || values.isEmpty()) {
                    throw unsupported("Moneda invalida en " + VARIABLE + ": " + currency);
                }
                Map<String, Amounts> byActivePrice = new LinkedHashMap<>();
                values.fields().forEachRemaining(amountEntry -> {
                    String activePrice = normalizeKey(amountEntry.getKey());
                    JsonNode amounts = amountEntry.getValue();
                    Structure structure = Structure.fromSize(amounts.isArray() ? amounts.size() : -1);
                    if (structure == null) {
                        throw unsupported("Importes invalidos para " + currency + " " + activePrice
                                + ": se esperaban 5 o 7 posiciones y se recibieron "
                                + (amounts.isArray() ? amounts.size() : "un valor no numerico"));
                    }
                    if (detectedStructure[0] == null) {
                        detectedStructure[0] = structure;
                    } else if (detectedStructure[0] != structure) {
                        throw unsupported("Estructura mixta en " + VARIABLE + ": se encontraron arreglos de "
                                + detectedStructure[0].size() + " y " + structure.size() + " posiciones");
                    }

                    BigDecimal[] parsed = new BigDecimal[structure.size()];
                    for (int index = 0; index < parsed.length; index++) {
                        JsonNode value = amounts.get(index);
                        if (!value.isNumber() || value.decimalValue().signum() < 0) {
                            throw unsupported("Importe invalido para " + currency + " " + activePrice
                                    + " en la posicion " + index);
                        }
                        parsed[index] = value.decimalValue();
                    }
                    validateAmounts(currency, activePrice, parsed, structure);
                    Amounts previous = byActivePrice.put(activePrice, Amounts.from(parsed, structure));
                    if (previous != null) {
                        throw unsupported("Precio activo duplicado para " + currency + " " + activePrice);
                    }
                });
                Map<String, Amounts> previous = currencies.put(currency, Map.copyOf(byActivePrice));
                if (previous != null) {
                    throw unsupported("Moneda duplicada en " + VARIABLE + ": " + currency);
                }
            });
            if (detectedStructure[0] == null) {
                throw unsupported(VARIABLE + " no contiene importes");
            }
            return new PayableAmounts(Map.copyOf(currencies), detectedStructure[0]);
        } catch (JsonProcessingException ex) {
            throw new LiberadosYaIntegrationException(VARIABLE + " no contiene JSON valido", ex);
        }
    }

    public void validateQuoteFormula(String script, Structure structure) {
        String body = quoteFunctionBody(script).replaceAll("\\s+", "").replace('"', '\'');
        require(body, "constcents=lyPayableAmounts[p.currency]?.[active];");
        require(body, "constcurrency=mode.kind==='dollar'?'USD':mode.kind==='usdt'?'USDT':'ARS';");
        require(body, "if(!cents)return{mode,currency,total:NaN,installment:NaN};");
        if (structure == Structure.SEVEN_VALUES) {
            require(body, "constcashArs=cents[0],transferArs=cents[5];");
            require(body, "consttotal=mode.kind==='dollar'?Math.ceil(cents[2]/100)*100:cents[6];");
            require(body, "transferReference:Math.ceil(cents[4]/100)*100");
            require(body, "constbasis=mode.base==='transfer'||mode.kind==='transfer'?transferArs:cashArs;");
            require(body, "constdivisor=mode.net?Math.round(mode.net*10000):10000;");
            require(body, "constinstallment=Math.ceil(basis*10000/(divisor*mode.count*100000))*100000;");
            require(body, "return{mode,currency,total:installment*mode.count,installment};");
            return;
        }
        require(body, "constrounding=roundUp?Math.ceil:Math.round;");
        require(body, "constcashArs=cents[0],transferArs=Math.ceil(cashArs*100/98);");
        require(body, "mode.kind==='dollar'?cents[roundUp?2:1]");
        require(body, "mode.kind==='usdt'?cents[roundUp?4:3]");
    }

    private static void validateAmounts(
            String currency,
            String activePrice,
            BigDecimal[] amounts,
            Structure structure
    ) {
        boolean zeroPrice = "0".equals(activePrice);
        for (int index = 0; index < amounts.length; index++) {
            if (zeroPrice && amounts[index].signum() != 0) {
                throw unsupported("La entrada cero de " + currency + " contiene un importe en la posicion " + index);
            }
            if (!zeroPrice && amounts[index].signum() <= 0) {
                throw unsupported("Importe no positivo para " + currency + " " + activePrice
                        + " en la posicion " + index);
            }
        }
        if (!zeroPrice && structure == Structure.SEVEN_VALUES && amounts[5].compareTo(amounts[0]) < 0) {
            throw unsupported("La transferencia ARS es menor al efectivo ARS para " + currency + " " + activePrice);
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
        return balanced(source, start, '{', '}', variable);
    }

    private String quoteFunctionBody(String script) {
        String source = script == null ? "" : script;
        Matcher matcher = QUOTE_FUNCTION_PATTERN.matcher(source);
        if (!matcher.find()) {
            throw unsupported("No se encontro la funcion quote()");
        }
        String function = balanced(source, matcher.end() - 1, '{', '}', "quote()");
        return function.substring(1, function.length() - 1);
    }

    private static String balanced(String source, int start, char opening, char closing, String label) {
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
            if (current == '\'' || current == '"' || current == '`') {
                inString = true;
                quote = current;
            } else if (current == opening) {
                depth++;
            } else if (current == closing) {
                depth--;
                if (depth == 0) {
                    return source.substring(start, index + 1);
                }
            }
        }
        throw unsupported(label + " esta incompleto");
    }

    private static void require(String body, String expected) {
        if (!body.contains(expected)) {
            throw unsupported("Cambio monetario no reconocido en quote(): " + expected);
        }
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

    public enum Structure {
        LEGACY_FIVE_VALUES(5),
        SEVEN_VALUES(7);

        private final int size;

        Structure(int size) {
            this.size = size;
        }

        public int size() {
            return size;
        }

        private static Structure fromSize(int size) {
            return size == 5 ? LEGACY_FIVE_VALUES : size == 7 ? SEVEN_VALUES : null;
        }
    }

    public record PayableAmounts(Map<String, Map<String, Amounts>> values, Structure structure) {

        public Amounts find(String currency, BigDecimal activePrice) {
            if (currency == null || activePrice == null) {
                return null;
            }
            Map<String, Amounts> byActivePrice = values.get(currency.trim().toUpperCase(Locale.ROOT));
            return byActivePrice == null ? null : byActivePrice.get(normalizedNumber(activePrice));
        }
    }

    public record Amounts(
            Structure structure,
            BigDecimal cashArs,
            BigDecimal amount1,
            BigDecimal amount2,
            BigDecimal amount3,
            BigDecimal amount4,
            BigDecimal publishedTransferArs,
            BigDecimal publishedUsdt
    ) {

        private static Amounts from(BigDecimal[] values, Structure structure) {
            return new Amounts(
                    structure,
                    values[0], values[1], values[2], values[3], values[4],
                    structure == Structure.SEVEN_VALUES ? values[5] : null,
                    structure == Structure.SEVEN_VALUES ? values[6] : null
            );
        }

        public BigDecimal transferArs() {
            if (structure == Structure.SEVEN_VALUES) {
                return publishedTransferArs;
            }
            return cashArs.multiply(ONE_HUNDRED)
                    .divide(LEGACY_TRANSFER_DENOMINATOR, 0, RoundingMode.CEILING);
        }

        public BigDecimal dollarCents(boolean roundUp) {
            if (structure == Structure.SEVEN_VALUES) {
                return amount2.divide(ONE_HUNDRED, 0, RoundingMode.CEILING).multiply(ONE_HUNDRED);
            }
            return roundUp ? amount2 : amount1;
        }

        public BigDecimal transferDollarReferenceCents() {
            return structure == Structure.SEVEN_VALUES
                    ? amount4.divide(ONE_HUNDRED, 0, RoundingMode.CEILING).multiply(ONE_HUNDRED)
                    : null;
        }

        public BigDecimal usdtCents(boolean roundUp) {
            return structure == Structure.SEVEN_VALUES ? publishedUsdt : roundUp ? amount4 : amount3;
        }
    }
}
