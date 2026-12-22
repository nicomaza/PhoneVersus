package celulares.cordobacelulares.integration.liberadosya.service;

import celulares.cordobacelulares.integration.liberadosya.config.LiberadosYaProperties;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.QuotationOrigin;
import celulares.cordobacelulares.integration.liberadosya.scraping.LiberadosYaPayableAmountsParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class LiberadosYaQuotationServiceTest {

    private static final String CURRENT_APP_JS = """
            const lyPayableAmounts = {
              "ARS": {
                "0":[0,0,0,0,0,0,0],
                "34000000":[34000000,19999,20000,20587,20588,35000000,20000],
                "51000000":[51000000,29999,30000,30882,30883,52500000,30000],
                "68000000":[68000000,39999,40000,41176,41177,70000000,40000],
                "85000000":[85000000,49999,50000,51470,51471,87500000,50000],
                "102000000":[102000000,59999,60000,61764,61765,105000000,60000]
              },
              "USD": {"0":[0,0,0,0,0,0,0]}
            };
            const settlement = 1 - 0.03;
            const options = [
              {name:'Efectivo en pesos', kind:'cash', count:1},
              {name:'Dólar billete', kind:'dollar', count:1},
              {name:'Transferencia en pesos', kind:'transfer', count:1},
              {name:'USDT criptomoneda', kind:'usdt', count:1},
              {name:'Tarjeta · 1 pago', count:1, net:(.96*settlement), base:'transfer'},
              {name:'QR · 1 pago', count:1, net:.97*settlement, base:'transfer'},
              {name:'Plan Z · 3 pagos', count:3, net:.89*settlement, base:'transfer'},
              {name:'Tarjeta · 3 cuotas', count:3, net:.88*settlement, base:'transfer'},
              {name:'Tarjeta · 6 cuotas', count:6, net:.82*settlement, base:'transfer'}
            ];
            function quote(p,index,color){
              const mode=options[index], active=Number(currentCash(p,color))||0;
              const cents=lyPayableAmounts[p.currency]?.[active];
              const currency=mode.kind==='dollar'?'USD':mode.kind==='usdt'?'USDT':'ARS';
              if(!cents)return {mode,currency,total:NaN,installment:NaN};
              const roundUp=p.net7Pricing||p.net10Pricing;
              const cashArs=cents[0],transferArs=cents[5];
              if(currency!=='ARS'){
                const total=mode.kind==='dollar'?Math.ceil(cents[2]/100)*100:cents[6];
                return {mode,currency,total,installment:total,...(mode.kind==='dollar'?{transferReference:Math.ceil(cents[4]/100)*100}:{})};
              }
              const basis=mode.base==='transfer'||mode.kind==='transfer'?transferArs:cashArs;
              const divisor=mode.net?Math.round(mode.net*10000):10000;
              const installment=Math.ceil(basis*10000/(divisor*mode.count*100000))*100000;
              return {mode,currency,total:installment*mode.count,installment};
            }
            """;

    private static final String CATALOG_JS = """
            window.catalogo = [
              ["Samsung","Samsung Galaxy A1 8GB 256GB",34000000,"ARS"],
              ["Xiaomi","Xiaomi Redmi A2 8GB 256GB",51000000,"ARS"],
              ["Motorola","Motorola Edge A3 8GB 256GB",68000000,"ARS"],
              ["Realme","Realme A4 8GB 256GB",85000000,"ARS"],
              ["Google","Google Pixel A5 8GB 256GB",102000000,"ARS"]
            ];
            """;

    private static final String FICHAS_JS = """
            window.fichas = [{},{},{},{},{}];
            window.fichas[0].referenceOnlyColors = ["Black"];
            """;

    private final AtomicReference<String> appJs = new AtomicReference<>(CURRENT_APP_JS);
    private final AtomicReference<String> fichasJs = new AtomicReference<>(FICHAS_JS);
    private HttpServer server;
    private LiberadosYaQuotationService service;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> respond(exchange, "text/html", """
                <script src='/catalogo.js'></script>
                <script src='/fichas.js'></script>
                <script src='/app.js'></script>
                """));
        server.createContext("/app.js", exchange -> respond(exchange, "application/javascript", appJs.get()));
        server.createContext("/catalogo.js", exchange -> respond(exchange, "application/javascript", CATALOG_JS));
        server.createContext("/fichas.js", exchange -> respond(exchange, "application/javascript", fichasJs.get()));
        server.start();

        LiberadosYaProperties properties = new LiberadosYaProperties();
        properties.setBaseUrl("http://localhost:" + server.getAddress().getPort());
        properties.setConnectTimeoutSeconds(2);
        properties.setReadTimeoutSeconds(2);
        ObjectMapper objectMapper = new ObjectMapper();
        service = new LiberadosYaQuotationService(
                properties,
                new LiberadosYaPayableAmountsParser(objectMapper),
                objectMapper
        );
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void extractsCurrentFormulaAndEstimatedReferenceRates() {
        LiberadosYaQuotationResponse response = service.getQuotations();

        assertThat(response.updateStatus()).isEqualTo(LiberadosYaQuotationResponse.UpdateStatus.CURRENT);
        assertThat(response.dolarBillete()).isEqualByComparingTo("1700.00");
        assertThat(response.usdt()).isEqualByComparingTo("1750.00");
        assertThat(response.dolarBilleteOrigen()).isEqualTo(QuotationOrigin.ESTIMADA);
        assertThat(response.usdtOrigen()).isEqualTo(QuotationOrigin.ESTIMADA);
        assertThat(response.transferencia()).isNotNull();
        assertThat(response.tarjeta1Pago()).isNotNull();
    }

    @Test
    void rejectsUnrecognizedPayableAmountIndexes() {
        appJs.set(CURRENT_APP_JS.replace("transferArs=cents[5]", "transferArs=cents[0]"));

        LiberadosYaQuotationResponse response = service.getQuotations();

        assertThat(response.updateStatus()).isEqualTo(LiberadosYaQuotationResponse.UpdateStatus.UNAVAILABLE);
        assertThat(response.errorMessage()).contains("quote()");
        assertThat(response.dolarBilleteOrigen()).isEqualTo(QuotationOrigin.NO_DISPONIBLE);
    }

    @Test
    void acceptsIrrelevantChangesInsideQuoteFunction() {
        appJs.set(CURRENT_APP_JS.replace(
                "function quote(p,index,color){",
                "function quote ( p, index, color ) { const harmlessUiRefactor = true;"
        ));

        LiberadosYaQuotationResponse response = service.getQuotations();

        assertThat(response.updateStatus()).isEqualTo(LiberadosYaQuotationResponse.UpdateStatus.CURRENT);
        assertThat(response.dolarBillete()).isEqualByComparingTo("1700.00");
        assertThat(response.usdt()).isEqualByComparingTo("1750.00");
    }

    @Test
    void updatesQuotationsWithCompressedFichas() {
        fichasJs.set("""
                window.fichas=(function(s){return [
                  {"attributes":[[s[0],s[1]]]},
                  {},{},{},{}
                ];})(["Memoria RAM física","8 GB"]);
                window.fichas[0].referenceOnlyColors=["Black"];
                """);

        LiberadosYaQuotationResponse response = service.getQuotations();

        assertThat(response.updateStatus()).isEqualTo(LiberadosYaQuotationResponse.UpdateStatus.CURRENT);
        assertThat(response.dolarBillete()).isEqualByComparingTo("1700.00");
        assertThat(response.usdt()).isEqualByComparingTo("1750.00");
        assertThat(response.transferencia()).isNotNull();
    }

    @Test
    void appliesMathRoundAndMathCeilToConcreteAmounts() {
        BigDecimal cashArs = new BigDecimal("980");
        BigDecimal settlement = new BigDecimal("0.97");
        BigDecimal transferArs = cashArs.multiply(new BigDecimal("100"))
                .divide(new BigDecimal("98"), MathContext.DECIMAL128)
                .setScale(0, RoundingMode.CEILING);

        assertThat(transferArs).isEqualByComparingTo("1000");
        assertRoundedTotals(transferArs, new BigDecimal("0.93"), 1075, 1076);
        assertRoundedTotals(transferArs, new BigDecimal("0.97").multiply(settlement), 1063, 1063);
    }

    private static void assertRoundedTotals(
            BigDecimal base,
            BigDecimal net,
            long expectedMathRound,
            long expectedMathCeil
    ) {
        BigDecimal total = base.divide(net, MathContext.DECIMAL128);
        assertThat(total.setScale(0, RoundingMode.HALF_UP).longValueExact()).isEqualTo(expectedMathRound);
        assertThat(total.setScale(0, RoundingMode.CEILING).longValueExact()).isEqualTo(expectedMathCeil);
    }

    private static void respond(HttpExchange exchange, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
