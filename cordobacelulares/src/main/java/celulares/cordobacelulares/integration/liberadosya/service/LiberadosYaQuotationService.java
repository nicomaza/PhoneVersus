package celulares.cordobacelulares.integration.liberadosya.service;

import celulares.cordobacelulares.integration.liberadosya.config.LiberadosYaProperties;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.MarkupByTransferScheme;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.QuotationOrigin;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.UpdateStatus;
import celulares.cordobacelulares.integration.liberadosya.exception.LiberadosYaIntegrationException;
import celulares.cordobacelulares.integration.liberadosya.scraping.LiberadosYaPayableAmountsParser;
import celulares.cordobacelulares.integration.liberadosya.scraping.LiberadosYaPayableAmountsParser.Amounts;
import celulares.cordobacelulares.integration.liberadosya.scraping.LiberadosYaPayableAmountsParser.PayableAmounts;
import celulares.cordobacelulares.integration.liberadosya.scraping.LiberadosYaPayableAmountsParser.Structure;
import celulares.cordobacelulares.utils.TiendaPorteDiagnostics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class LiberadosYaQuotationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(LiberadosYaQuotationService.class);
    private static final Duration CACHE_TTL = Duration.ofHours(6);
    private static final int MAX_HTML_LENGTH = 2_000_000;
    private static final int MAX_SCRIPT_LENGTH = 4_000_000;
    private static final int MIN_REFERENCE_SAMPLES = 5;
    private static final String USER_AGENT = "CordobaCelulares-LiberadosYaQuotations/1.0";
    private static final String NUMBER = "(?:\\d+(?:\\.\\d*)?|\\.\\d+)";
    private static final MathContext CALCULATION_CONTEXT = MathContext.DECIMAL128;
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final BigDecimal MIN_REFERENCE_CASH_CENTS = new BigDecimal("20000000");
    private static final BigDecimal TEN_THOUSAND = new BigDecimal("10000");
    private static final BigDecimal INSTALLMENT_STEP_CENTS = new BigDecimal("100000");
    private static final Set<String> NEW_PHONE_CATEGORIES = Set.of(
            "Samsung", "Xiaomi", "Motorola", "Infinix", "Google", "iPhone", "Realme", "Otros celulares"
    );
    private static final Pattern NON_NEW_PHONE_PATTERN = Pattern.compile(
            "\\b(?:usad[oa]s?|seminuev[oa]s?|AS IS|tablet|pad|tab|ipad|buds|airpods|watch|cargador|adaptador|funda|cable)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern OPTIONS_PATTERN = Pattern.compile(
            "const\\s+options\\s*=\\s*\\[(.*?)]\\s*;",
            Pattern.DOTALL
    );
    private static final Pattern OPTION_PATTERN = Pattern.compile("\\{([^{}]+)}");
    private static final Pattern OPTION_NAME_PATTERN = Pattern.compile("name\\s*:\\s*(['\"])(.*?)\\1");
    private static final Pattern OPTION_KIND_PATTERN = Pattern.compile("kind\\s*:\\s*(['\"])(.*?)\\1");
    private static final Pattern OPTION_COUNT_PATTERN = Pattern.compile("count\\s*:\\s*(\\d+)");
    private static final Pattern OPTION_NET_PATTERN = Pattern.compile("net\\s*:\\s*([^,}]+)");
    private static final Pattern OPTION_BASE_PATTERN = Pattern.compile("base\\s*:\\s*(['\"])(.*?)\\1");
    private final LiberadosYaProperties properties;
    private final LiberadosYaPayableAmountsParser payableAmountsParser;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Object refreshLock = new Object();

    private volatile Snapshot lastValid;
    private volatile Instant lastAttemptAt;

    public LiberadosYaQuotationService(
            LiberadosYaProperties properties,
            LiberadosYaPayableAmountsParser payableAmountsParser,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.payableAmountsParser = payableAmountsParser;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, properties.getConnectTimeoutSeconds())))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public LiberadosYaQuotationResponse getQuotations() {
        Instant now = Instant.now();
        Snapshot current = lastValid;
        if (isFresh(current, now)) {
            return response(current, UpdateStatus.CURRENT, null);
        }

        synchronized (refreshLock) {
            now = Instant.now();
            current = lastValid;
            if (isFresh(current, now)) {
                return response(current, UpdateStatus.CURRENT, null);
            }

            lastAttemptAt = now;
            try {
                Snapshot refreshed = fetchAndParse(now);
                lastValid = refreshed;
                return response(refreshed, UpdateStatus.CURRENT, null);
            } catch (RuntimeException ex) {
                String error = safeError(ex);
                LOGGER.warn(
                        "No se pudieron actualizar las cotizaciones de LiberadosYa. cid={} lastValidAt={} cause={}",
                        TiendaPorteDiagnostics.currentCorrelationId(),
                        current == null ? null : current.obtainedAt(),
                        error
                );
                return current == null
                        ? response(null, UpdateStatus.UNAVAILABLE, error)
                        : response(current, UpdateStatus.STALE, error);
            }
        }
    }

    private Snapshot fetchAndParse(Instant obtainedAt) {
        URI baseUri = URI.create(properties.normalizedBaseUrl() + "/");
        String html = fetch(baseUri, "text/html,*/*", MAX_HTML_LENGTH);
        URI appJsUri = locateAsset(baseUri, html, "app.js");
        URI catalogUri = locateAsset(baseUri, html, "catalogo.js");
        URI fichasUri = locateAsset(baseUri, html, "fichas.js");
        String appScript = fetch(appJsUri, "application/javascript,text/javascript,*/*", MAX_SCRIPT_LENGTH);
        String catalogScript = fetch(catalogUri, "application/javascript,text/javascript,*/*", MAX_SCRIPT_LENGTH);
        String fichasScript = fetch(fichasUri, "application/javascript,text/javascript,*/*", MAX_SCRIPT_LENGTH);
        PayableAmounts payableAmounts = payableAmountsParser.parse(appScript);
        payableAmountsParser.validateQuoteFormula(appScript, payableAmounts.structure());
        List<ProductSample> samples = productSamples(catalogScript, fichasScript, payableAmounts);
        ParsedQuotation parsed = parseScript(appScript, payableAmounts, samples);
        ReferenceRates referenceRates = referenceRates(samples);
        return new Snapshot(obtainedAt, appJsUri.toString(), parsed, referenceRates);
    }

    private URI locateAsset(URI baseUri, String html, String fileName) {
        Document document = Jsoup.parse(html, baseUri.toString());
        URI selected = null;
        for (Element script : document.select("script[src]")) {
            URI candidate;
            try {
                candidate = baseUri.resolve(script.attr("src"));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            String path = candidate.getPath() == null ? "" : candidate.getPath();
            if (!(path.equals("/" + fileName) || path.endsWith("/" + fileName))) {
                continue;
            }
            if (!sameOrigin(baseUri, candidate)) {
                throw new LiberadosYaIntegrationException("El " + fileName + " de LiberadosYa apunta a un origen no permitido");
            }
            if (selected != null && !selected.equals(candidate)) {
                throw new LiberadosYaIntegrationException("Se encontraron multiples versiones de " + fileName + " en LiberadosYa");
            }
            selected = candidate;
        }
        if (selected == null) {
            throw new LiberadosYaIntegrationException("No se encontro la version vigente de " + fileName + " en LiberadosYa");
        }
        return selected;
    }

    private boolean sameOrigin(URI baseUri, URI candidate) {
        return baseUri.getScheme().equalsIgnoreCase(candidate.getScheme())
                && baseUri.getHost().equalsIgnoreCase(candidate.getHost())
                && effectivePort(baseUri) == effectivePort(candidate);
    }

    private int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private ParsedQuotation parseScript(
            String script,
            PayableAmounts payableAmounts,
            List<ProductSample> samples
    ) {
        BigDecimal settlement = settlement(script);
        validateNet("settlement", settlement);

        Map<String, PaymentOption> options = paymentOptions(script, settlement);
        requireKind(options, "efectivo en pesos", "cash", 1);
        requireKind(options, "dolar billete", "dollar", 1);
        PaymentOption transferencia = requireKind(options, "transferencia en pesos", "transfer", 1);
        requireKind(options, "usdt criptomoneda", "usdt", 1);
        PaymentOption tarjeta1 = requireNet(options, "tarjeta 1 pago", 1, "transfer");
        PaymentOption qr1 = requireNet(options, "qr 1 pago", 1, "transfer");
        PaymentOption planZ3 = requireNet(options, "plan z 3 pagos", 3, "transfer");
        PaymentOption tarjeta3 = requireNet(options, "tarjeta 3 cuotas", 3, "transfer");
        PaymentOption tarjeta6 = requireNet(options, "tarjeta 6 cuotas", 6, "transfer");

        return new ParsedQuotation(
                markupByScheme(samples, transferencia, payableAmounts.structure()),
                markupByScheme(samples, tarjeta1, payableAmounts.structure()),
                markupByScheme(samples, qr1, payableAmounts.structure()),
                markupByScheme(samples, planZ3, payableAmounts.structure()),
                markupByScheme(samples, tarjeta3, payableAmounts.structure()),
                markupByScheme(samples, tarjeta6, payableAmounts.structure())
        );
    }

    private BigDecimal settlement(String script) {
        Pattern pattern = Pattern.compile(
                "const\\s+settlement\\s*=\\s*1\\s*-\\s*(" + NUMBER + ")\\s*;"
        );
        Matcher matcher = pattern.matcher(script);
        if (!matcher.find()) {
            throw unsupported("No se pudo interpretar la formula settlement");
        }
        return BigDecimal.ONE.subtract(new BigDecimal(matcher.group(1)));
    }

    private Map<String, PaymentOption> paymentOptions(String script, BigDecimal settlement) {
        Matcher optionsMatcher = OPTIONS_PATTERN.matcher(script);
        if (!optionsMatcher.find()) {
            throw unsupported("No se pudo interpretar el arreglo options");
        }
        Map<String, PaymentOption> options = new LinkedHashMap<>();
        Matcher optionMatcher = OPTION_PATTERN.matcher(optionsMatcher.group(1));
        while (optionMatcher.find()) {
            String body = optionMatcher.group(1);
            String name = requiredGroup(OPTION_NAME_PATTERN, body, "nombre de medio de pago");
            String key = normalizeName(name);
            String kind = optionalGroup(OPTION_KIND_PATTERN, body);
            String countValue = requiredGroup(OPTION_COUNT_PATTERN, body, "cantidad de pagos para " + name);
            String netExpression = optionalGroup(OPTION_NET_PATTERN, body);
            String base = optionalGroup(OPTION_BASE_PATTERN, body);
            if (base != null && !"transfer".equals(base)) {
                throw unsupported("Base no soportada para " + name);
            }
            BigDecimal net = netExpression == null ? null : parseNet(netExpression, settlement, name);
            PaymentOption previous = options.put(key, new PaymentOption(kind, Integer.parseInt(countValue), net, base));
            if (previous != null) {
                throw unsupported("Medio de pago duplicado en options: " + name);
            }
        }
        return options;
    }

    private BigDecimal parseNet(String expression, BigDecimal settlement, String optionName) {
        String normalized = expression.replaceAll("\\s+", "");
        while (normalized.startsWith("(") && normalized.endsWith(")")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        Pattern pattern = Pattern.compile("^(" + NUMBER + ")(\\*settlement)?$");
        Matcher matcher = pattern.matcher(normalized);
        if (!matcher.matches()) {
            throw unsupported("Formula net no soportada para " + optionName);
        }
        BigDecimal net = new BigDecimal(matcher.group(1));
        if (matcher.group(2) != null) {
            net = net.multiply(settlement, CALCULATION_CONTEXT);
        }
        validateNet("net de " + optionName, net);
        return net;
    }

    private PaymentOption requireKind(Map<String, PaymentOption> options, String name, String expectedKind, int expectedCount) {
        PaymentOption option = requireOption(options, name);
        if (!expectedKind.equals(option.kind()) || option.count() != expectedCount
                || option.net() != null || option.base() != null) {
            throw unsupported("Definicion no soportada para " + name);
        }
        return option;
    }

    private PaymentOption requireNet(
            Map<String, PaymentOption> options,
            String name,
            int expectedCount,
            String expectedBase
    ) {
        PaymentOption option = requireOption(options, name);
        if (option.kind() != null || option.count() != expectedCount || option.net() == null
                || !java.util.Objects.equals(expectedBase, option.base())) {
            throw unsupported("Definicion no soportada para " + name);
        }
        return option;
    }

    private PaymentOption requireOption(Map<String, PaymentOption> options, String name) {
        PaymentOption option = options.get(normalizeName(name));
        if (option == null) {
            throw unsupported("No se encontro el medio de pago " + name);
        }
        return option;
    }

    private MarkupByTransferScheme markupByScheme(
            List<ProductSample> samples,
            PaymentOption option,
            Structure structure
    ) {
        if (samples.size() < MIN_REFERENCE_SAMPLES) {
            return null;
        }
        return new MarkupByTransferScheme(
                medianMarkup(samples, option, structure, false),
                medianMarkup(samples, option, structure, true)
        );
    }

    private BigDecimal medianMarkup(
            List<ProductSample> samples,
            PaymentOption option,
            Structure structure,
            boolean roundUp
    ) {
        List<BigDecimal> markups = new ArrayList<>();
        for (ProductSample sample : samples) {
            BigDecimal total = quotedArsTotal(sample.amounts(), option, structure, roundUp);
            if (total != null && total.signum() > 0 && sample.amounts().cashArs().signum() > 0) {
                markups.add(total.divide(sample.amounts().cashArs(), CALCULATION_CONTEXT)
                        .subtract(BigDecimal.ONE)
                        .multiply(ONE_HUNDRED));
            }
        }
        return median(markups, 4);
    }

    private BigDecimal quotedArsTotal(
            Amounts amounts,
            PaymentOption option,
            Structure structure,
            boolean roundUp
    ) {
        BigDecimal basis = "transfer".equals(option.base()) || "transfer".equals(option.kind())
                ? amounts.transferArs()
                : amounts.cashArs();
        if (structure == Structure.LEGACY_FIVE_VALUES) {
            if (option.net() == null) {
                return basis;
            }
            return basis.divide(option.net(), CALCULATION_CONTEXT)
                    .setScale(0, roundUp ? RoundingMode.CEILING : RoundingMode.HALF_UP);
        }
        BigDecimal divisor = option.net() == null
                ? TEN_THOUSAND
                : option.net().multiply(TEN_THOUSAND).setScale(0, RoundingMode.HALF_UP);
        BigDecimal installment = basis.multiply(TEN_THOUSAND)
                .divide(
                        divisor.multiply(BigDecimal.valueOf(option.count())).multiply(INSTALLMENT_STEP_CENTS),
                        0,
                        RoundingMode.CEILING
                )
                .multiply(INSTALLMENT_STEP_CENTS);
        return installment.multiply(BigDecimal.valueOf(option.count()));
    }

    private List<ProductSample> productSamples(
            String catalogScript,
            String fichasScript,
            PayableAmounts payableAmounts
    ) {
        JsonNode catalog = assignedArray(catalogScript, "catalogo");
        JsonNode fichas = assignedArray(fichasScript, "fichas");
        if (catalog.size() != fichas.size()) {
            throw unsupported("catalogo.js y fichas.js no tienen la misma cantidad de elementos");
        }
        List<ProductSample> samples = new ArrayList<>();
        for (int index = 0; index < catalog.size(); index++) {
            JsonNode product = catalog.get(index);
            JsonNode ficha = fichas.get(index);
            if (product == null || !product.isArray() || product.size() != 4
                    || !product.get(0).isTextual() || !product.get(1).isTextual()
                    || !(product.get(2).isNumber() || product.get(2).isNull())
                    || !product.get(3).isTextual()) {
                throw unsupported("Entrada invalida en catalogo.js, indice " + index);
            }
            if (ficha != null && !ficha.isNull() && !ficha.isObject()) {
                throw unsupported("Ficha invalida en el indice " + index);
            }
            String category = product.get(0).textValue().trim();
            String name = product.get(1).textValue().trim().replaceAll("(?i)con cargador", "");
            JsonNode activePrice = product.get(2);
            String currency = product.get(3).textValue().trim().toUpperCase(Locale.ROOT);
            if (!NEW_PHONE_CATEGORIES.contains(category)
                    || NON_NEW_PHONE_PATTERN.matcher(name).find()
                    || activePrice == null || !activePrice.isNumber()
                    || activePrice.decimalValue().compareTo(MIN_REFERENCE_CASH_CENTS) < 0
                    || !"ARS".equals(currency)
                    || (ficha != null && ficha.path("retiredFromStorefront").asBoolean(false))) {
                continue;
            }
            Amounts amounts = payableAmounts.find(currency, activePrice.decimalValue());
            if (amounts == null || amounts.cashArs().signum() <= 0
                    || amounts.transferArs().signum() <= 0
                    || amounts.dollarCents(isRoundUp(ficha)).signum() <= 0
                    || amounts.usdtCents(isRoundUp(ficha)).signum() <= 0) {
                throw unsupported("Importes incompletos para el celular " + name + " en el indice " + index);
            }
            samples.add(new ProductSample(amounts, isRoundUp(ficha)));
        }
        return List.copyOf(samples);
    }

    private boolean isRoundUp(JsonNode ficha) {
        return ficha != null && (ficha.path("net7Pricing").asBoolean(false)
                || ficha.path("net10Pricing").asBoolean(false));
    }

    private JsonNode assignedArray(String script, String variable) {
        String source = script == null ? "" : script;
        Matcher assignment = Pattern.compile("\\bwindow\\." + Pattern.quote(variable) + "\\s*=").matcher(source);
        if (!assignment.find()) {
            throw unsupported("No se pudo interpretar window." + variable);
        }
        int start = assignment.end();
        while (start < source.length() && Character.isWhitespace(source.charAt(start))) {
            start++;
        }
        if (start >= source.length() || source.charAt(start) != '[') {
            throw unsupported("No se pudo interpretar window." + variable);
        }
        try {
            JsonNode value = objectMapper.readTree(balancedArray(source, start, variable));
            if (value == null || !value.isArray()) {
                throw unsupported("window." + variable + " no es un arreglo");
            }
            return value;
        } catch (JsonProcessingException ex) {
            throw new LiberadosYaIntegrationException("window." + variable + " no contiene JSON valido", ex);
        }
    }

    private String balancedArray(String source, int start, String variable) {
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
            } else if (current == '[') {
                depth++;
            } else if (current == ']') {
                depth--;
                if (depth == 0) {
                    return source.substring(start, index + 1);
                }
            }
        }
        throw unsupported("window." + variable + " esta incompleto");
    }

    private ReferenceRates referenceRates(List<ProductSample> samples) {
        List<BigDecimal> dollarRates = new ArrayList<>();
        List<BigDecimal> usdtRates = new ArrayList<>();
        for (ProductSample sample : samples) {
            Amounts amounts = sample.amounts();
            BigDecimal dollar = amounts.dollarCents(sample.roundUp());
            BigDecimal usdt = amounts.usdtCents(sample.roundUp());
            if (dollar.signum() > 0) {
                dollarRates.add(amounts.cashArs().divide(dollar, CALCULATION_CONTEXT));
            }
            if (usdt.signum() > 0) {
                usdtRates.add(amounts.transferArs().divide(usdt, CALCULATION_CONTEXT));
            }
        }
        BigDecimal dollar = median(dollarRates, 2);
        BigDecimal usdt = median(usdtRates, 2);
        return new ReferenceRates(
                dollar,
                usdt,
                dollar == null ? QuotationOrigin.NO_DISPONIBLE : QuotationOrigin.ESTIMADA,
                usdt == null ? QuotationOrigin.NO_DISPONIBLE : QuotationOrigin.ESTIMADA
        );
    }

    private BigDecimal median(List<BigDecimal> values, int scale) {
        if (values.size() < MIN_REFERENCE_SAMPLES) {
            return null;
        }
        List<BigDecimal> sorted = values.stream().sorted(Comparator.naturalOrder()).toList();
        int middle = sorted.size() / 2;
        BigDecimal result = sorted.size() % 2 == 1
                ? sorted.get(middle)
                : sorted.get(middle - 1).add(sorted.get(middle)).divide(BigDecimal.valueOf(2), CALCULATION_CONTEXT);
        return result.setScale(scale, RoundingMode.HALF_UP);
    }

    private LiberadosYaQuotationResponse response(Snapshot snapshot, UpdateStatus status, String errorMessage) {
        ParsedQuotation quotation = snapshot == null ? null : snapshot.quotation();
        ReferenceRates rates = snapshot == null ? null : snapshot.referenceRates();
        return new LiberadosYaQuotationResponse(
                snapshot == null ? null : snapshot.obtainedAt(),
                lastAttemptAt,
                status,
                status != UpdateStatus.CURRENT,
                snapshot == null ? null : snapshot.sourceAppJsUrl(),
                rates == null ? null : rates.dolarBillete(),
                rates == null ? null : rates.usdt(),
                rates == null ? QuotationOrigin.NO_DISPONIBLE : rates.dolarBilleteOrigen(),
                rates == null ? QuotationOrigin.NO_DISPONIBLE : rates.usdtOrigen(),
                quotation == null ? null : quotation.transferencia(),
                quotation == null ? null : quotation.tarjeta1Pago(),
                quotation == null ? null : quotation.qr1Pago(),
                quotation == null ? null : quotation.planZ3Pagos(),
                quotation == null ? null : quotation.tarjeta3Pagos(),
                quotation == null ? null : quotation.tarjeta6Pagos(),
                errorMessage
        );
    }

    private String fetch(URI uri, String accept, int maxLength) {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(Math.max(1, properties.getReadTimeoutSeconds())))
                .header("Accept", accept)
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        try {
            HttpResponse<String> response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new LiberadosYaIntegrationException("LiberadosYa respondio " + response.statusCode());
            }
            String body = response.body();
            if (body == null || body.isBlank()) {
                throw new LiberadosYaIntegrationException("LiberadosYa devolvio una respuesta vacia");
            }
            if (body.length() > maxLength) {
                throw new LiberadosYaIntegrationException("La respuesta de LiberadosYa supera el limite permitido");
            }
            return body;
        } catch (HttpTimeoutException ex) {
            throw new LiberadosYaIntegrationException("Timeout al consultar cotizaciones de LiberadosYa", ex);
        } catch (IOException ex) {
            throw new LiberadosYaIntegrationException("No se pudieron consultar las cotizaciones de LiberadosYa", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new LiberadosYaIntegrationException("Consulta de cotizaciones de LiberadosYa interrumpida", ex);
        }
    }

    private boolean isFresh(Snapshot snapshot, Instant now) {
        return snapshot != null && now.isBefore(snapshot.obtainedAt().plus(CACHE_TTL));
    }

    private String normalizeName(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .trim()
                .replaceAll("\\s+", " ");
    }

    private String requiredGroup(Pattern pattern, String value, String label) {
        String result = optionalGroup(pattern, value);
        if (result == null) {
            throw unsupported("No se pudo interpretar " + label);
        }
        return result;
    }

    private String optionalGroup(Pattern pattern, String value) {
        Matcher matcher = pattern.matcher(value);
        return matcher.find() ? matcher.group(matcher.groupCount()) : null;
    }

    private void validateNet(String label, BigDecimal value) {
        if (value.signum() <= 0 || value.compareTo(BigDecimal.ONE) > 0) {
            throw unsupported(label + " esta fuera del rango permitido");
        }
    }

    private LiberadosYaIntegrationException unsupported(String message) {
        return new LiberadosYaIntegrationException(message);
    }

    private String safeError(RuntimeException ex) {
        Throwable root = TiendaPorteDiagnostics.rootCause(ex);
        String message = root == null || root.getMessage() == null || root.getMessage().isBlank()
                ? ex.getMessage()
                : root.getMessage();
        if (message == null || message.isBlank()) {
            message = ex.getClass().getSimpleName();
        }
        message = message.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ").trim();
        return message.length() <= 300 ? message : message.substring(0, 300);
    }

    private record PaymentOption(String kind, int count, BigDecimal net, String base) {
    }

    private record ProductSample(Amounts amounts, boolean roundUp) {
    }

    private record ReferenceRates(
            BigDecimal dolarBillete,
            BigDecimal usdt,
            QuotationOrigin dolarBilleteOrigen,
            QuotationOrigin usdtOrigen
    ) {
    }

    private record ParsedQuotation(
            MarkupByTransferScheme transferencia,
            MarkupByTransferScheme tarjeta1Pago,
            MarkupByTransferScheme qr1Pago,
            MarkupByTransferScheme planZ3Pagos,
            MarkupByTransferScheme tarjeta3Pagos,
            MarkupByTransferScheme tarjeta6Pagos
    ) {
    }

    private record Snapshot(
            Instant obtainedAt,
            String sourceAppJsUrl,
            ParsedQuotation quotation,
            ReferenceRates referenceRates
    ) {
    }
}
