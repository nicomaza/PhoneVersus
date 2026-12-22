package celulares.cordobacelulares.integration.liberadosya.scraping;

import celulares.cordobacelulares.integration.liberadosya.config.LiberadosYaProperties;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaProduct;
import celulares.cordobacelulares.integration.liberadosya.exception.LiberadosYaIntegrationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiberadosYaCatalogScriptParserTest {

    private static final String PRICING = """
            'use strict';
            function rankedPrices(product,color){return [currentCash(product,color)];}
            function currentCash(product,color){return product.colorPrices?.[color]??product.cash;}
            """;

    private static final String APP = """
            const lyPayableAmounts = {
              "ARS": {
                "17000000":[17000000,10000,10001,10205,10206],
                "18000000":[18000000,10588,10589,10805,10806],
                "19000000":[19000000,11176,11177,11405,11406]
              },
              "USD": {"10000":[17000000,10000,10001,10205,10206]}
            };
            const storefrontPhoneTitles={"0":"Xiaomi Redmi Note 14 Pro 5G 256GB 8RAM"};
            const products = window.catalogo.map(([category,sourceName,cash,currency],i)=>({
              id:i,category,sourceName,name:sourceName,cash,currency,
              ...window.fichas[i],
              ...(window.fichas[i]?.retiredFromStorefront===true?{cash:null}:{}),
              ...(storefrontPhoneTitles[i]?{name:storefrontPhoneTitles[i],previousDisplayName:sourceName}:{})
            }));
            const hasPublicPrice=product=>Number.isFinite(product.cash)&&product.cash>0;
            function quote(p,index,color) {
              const mode=options[index], active=Number(currentCash(p,color))||0;
              const cents=lyPayableAmounts[p.currency]?.[active];
              const currency=mode.kind==='dollar'?'USD':mode.kind==='usdt'?'USDT':'ARS';
              if(!cents)return {mode,currency,total:NaN,installment:NaN};
              const roundUp=p.net7Pricing||p.net10Pricing;
              const rounding=roundUp?Math.ceil:Math.round;
              const cashArs=cents[0],transferArs=Math.ceil(cashArs*100/98);
              const total=mode.net?rounding((mode.base==='transfer'?transferArs:cashArs)/mode.net):mode.kind==='dollar'?cents[roundUp?2:1]:mode.kind==='usdt'?cents[roundUp?4:3]:mode.kind==='transfer'?transferArs:cashArs;
              return {mode,currency,total,installment:Math.round(total/mode.count)};
            }
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final LiberadosYaCatalogScriptParser parser = new LiberadosYaCatalogScriptParser(
            objectMapper,
            new LiberadosYaPayableAmountsParser(objectMapper)
    );

    @Test
    void extractsPublishedProductsTitlesVariantsAndRealArsUsdQuotesFromCents() {
        String catalog = """
                window.catalogo = [
                  ["Xiaomi","Xiaomi REDMI NOTE 14 PRO 5G 8GB 256GB",17000000,"ARS"],
                  ["Samsung","Samsung Galaxy A55 5G 8GB 256GB",20000000,"ARS"],
                  ["Motorola","Motorola Edge 50 5G 8GB 256GB",null,"ARS"],
                  ["iPhone","iPhone 16 128GB",10000,"USD"]
                ];
                """;
        String fichas = """
                window.fichas = [
                  {
                    "attributes":[["Memoria RAM física","8 GB"],["Almacenamiento","256 GB"]],
                    "colors":["Black","Blue","Red"],
                    "colorPrices":{"Black":17000000,"Blue":18000000,"Red":19000000},
                    "net7Pricing":true,
                    "image":"/images/redmi.webp"
                  },
                  {"retiredFromStorefront":true},
                  {"colorPrices":{"Green":30000000}},
                  {"colors":["Black"]}
                ];
                """;

        LiberadosYaCatalogScriptParser.ParsedCatalog result = parse(catalog, fichas, APP);

        assertThat(result.sourceProducts()).isEqualTo(4);
        assertThat(result.retiredProducts()).isEqualTo(1);
        assertThat(result.unpublishedProducts()).isEqualTo(1);
        assertThat(result.unverifiableProducts()).isZero();
        assertThat(result.products()).hasSize(2);

        LiberadosYaProduct xiaomi = result.products().get(0);
        assertThat(xiaomi.getNombre()).isEqualTo("Xiaomi Redmi Note 14 Pro 5G 256GB 8RAM");
        assertThat(xiaomi.getPrecios().getArs().getEfectivo()).isEqualByComparingTo("170000.00");
        assertThat(xiaomi.getPrecios().getArs().getActual()).isEqualByComparingTo("173469.39");
        assertThat(xiaomi.getPrecios().getUsd().getEfectivo()).isEqualByComparingTo("100.01");
        assertThat(xiaomi.getPreciosPorVariante()).containsOnlyKeys("Black", "Blue", "Red");
        assertThat(xiaomi.getPreciosPorVariante().get("Blue").getArs().getEfectivo())
                .isEqualByComparingTo("180000.00");
        assertThat(xiaomi.getPreciosPorVariante().get("Blue").getUsd().getEfectivo())
                .isEqualByComparingTo("105.89");
        assertThat(xiaomi.getPreciosPorVariante().get("Red").getArs().getEfectivo())
                .isEqualByComparingTo("190000.00");
        assertThat(xiaomi.getEspecificaciones().get("Ficha tecnica"))
                .containsEntry("Memoria RAM física", "8 GB");

        LiberadosYaProduct iphone = result.products().get(1);
        assertThat(iphone.getPrecios().getArs().getEfectivo()).isEqualByComparingTo("170000.00");
        assertThat(iphone.getPrecios().getUsd().getEfectivo()).isEqualByComparingTo("100.00");
    }

    @Test
    void acceptsIrrelevantPricingFunctionRefactorWhenAmountsRemainVerifiable() {
        LiberadosYaCatalogScriptParser.ParsedCatalog result = parser.parse(
                URI.create("https://example.test/"),
                URI.create("https://example.test/catalogo.js?v=1"),
                "window.catalogo=[[\"Xiaomi\",\"Modelo\",17000000,\"ARS\"]];",
                URI.create("https://example.test/fichas.js?v=2"),
                "window.fichas=[{}];",
                URI.create("https://example.test/pricing.js?v=3"),
                "function completelyRefactoredPricing(product){return product.cash;}",
                URI.create("https://example.test/app.js?v=4"),
                APP,
                Instant.parse("2026-01-01T00:00:00Z")
        );

        assertThat(result.products()).hasSize(1);
        assertThat(result.products().get(0).getPrecios().getArs().getEfectivo())
                .isEqualByComparingTo("170000.00");
    }

    @Test
    void parsesCompressedFichasDictionaryWithoutExecutingJavascript() {
        String catalog = "window.catalogo=[[\"Xiaomi\",\"Modelo\",17000000,\"ARS\"]];";
        String fichas = """
                // generado
                window.fichas=(function(s){return [{
                  "attributes":[[s[0],s[1]],["Texto literal","s[2]"]],
                  "colors":[s[2]],
                  "colorPrices":{"Blue":18000000},
                  "image":s[3]
                }];})(["Memoria RAM física","8 GB","Blue","/images/modelo.webp"]);
                window.fichas[0].ignoredAfterAssignment = true;
                """;

        LiberadosYaProduct product = parse(catalog, fichas, APP).products().get(0);

        assertThat(product.getEspecificaciones().get("Ficha tecnica"))
                .containsEntry("Memoria RAM física", "8 GB")
                .containsEntry("Texto literal", "s[2]");
        assertThat(product.getColores()).containsExactly("Blue");
        assertThat(product.getPreciosPorVariante().get("Blue").getArs().getEfectivo())
                .isEqualByComparingTo("180000.00");
        assertThat(product.getImagenPrincipal()).isEqualTo("https://example.test/images/modelo.webp");
    }

    @Test
    void rejectsCompressedFichasDictionaryIndexesOutsideItsBounds() {
        String catalog = "window.catalogo=[[\"Xiaomi\",\"Modelo\",17000000,\"ARS\"]];";
        String fichas = "window.fichas=(function(s){return [{\"attributes\":[[s[1],\"valor\"]]}];})([\"Modelo\"]);";

        assertThatThrownBy(() -> parse(catalog, fichas, APP))
                .isInstanceOf(LiberadosYaIntegrationException.class)
                .hasMessageContaining("fuera de rango")
                .hasMessageContaining("1");
    }

    @Test
    void rejectsUnexpectedJavascriptInsideCompressedFichas() {
        String catalog = "window.catalogo=[[\"Xiaomi\",\"Modelo\",17000000,\"ARS\"]];";
        String fichas = "window.fichas=(function(s){alert(1);return [{}];})([]);";

        assertThatThrownBy(() -> parse(catalog, fichas, APP))
                .isInstanceOf(LiberadosYaIntegrationException.class)
                .hasMessageContaining("Formato comprimido invalido");
    }

    @Test
    void keepsVerifiedProductsWhenAnotherPublishedPriceCannotBeVerified() {
        String catalog = """
                window.catalogo=[
                  ["Xiaomi","Modelo válido",17000000,"ARS"],
                  ["Xiaomi","Modelo sin importes",30360350,"ARS"]
                ];
                """;
        String fichas = "window.fichas=[{},{}];";

        LiberadosYaCatalogScriptParser.ParsedCatalog result = parse(catalog, fichas, APP);

        assertThat(result.products()).extracting(LiberadosYaProduct::getNombre).containsExactly("Xiaomi Redmi Note 14 Pro 5G 256GB 8RAM");
        assertThat(result.unverifiableProducts()).isEqualTo(1);
    }

    @Test
    void keepsBaseAndVerifiedColorPricesWhenOneVariantCannotBeVerified() {
        String catalog = "window.catalogo=[[\"Accesorios\",\"Producto\",17000000,\"ARS\"]];";
        String fichas = """
                window.fichas=[{
                  "colors":["Black","Blue"],
                  "colorPrices":{"Black":18000000,"Blue":30360350}
                }];
                """;

        LiberadosYaProduct product = parse(catalog, fichas, APP).products().get(0);

        assertThat(product.getPrecios().getArs().getEfectivo()).isEqualByComparingTo("170000.00");
        assertThat(product.getPreciosPorVariante()).containsOnlyKeys("Black");
        assertThat(product.getColores()).containsExactly("Black", "Blue");
    }

    @Test
    void discoversVersionedAssetsFromHtmlWithoutHardcodingHashes() {
        LiberadosYaProperties properties = new LiberadosYaProperties();
        properties.setRequestDelayMs(0);
        LiberadosYaScrapingClient client = new LiberadosYaScrapingClient(
                properties,
                parser,
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC),
                HttpClient.newHttpClient()
        );
        String html = """
                <script src="catalogo.js?v=cat-123"></script>
                <script src="/assets/fichas.js?v=fichas-456"></script>
                <script src="pricing.js?v=pricing-789"></script>
                <script src="app.js?v=app-abc"></script>
                """;

        Map<LiberadosYaScrapingClient.Asset, URI> assets = client.locateAssets(URI.create("https://example.test/"), html);

        assertThat(assets.get(LiberadosYaScrapingClient.Asset.CATALOG).toString())
                .isEqualTo("https://example.test/catalogo.js?v=cat-123");
        assertThat(assets.get(LiberadosYaScrapingClient.Asset.FICHAS).toString())
                .isEqualTo("https://example.test/assets/fichas.js?v=fichas-456");
        assertThat(assets.get(LiberadosYaScrapingClient.Asset.PRICING).toString())
                .isEqualTo("https://example.test/pricing.js?v=pricing-789");
        assertThat(assets.get(LiberadosYaScrapingClient.Asset.APP).toString())
                .isEqualTo("https://example.test/app.js?v=app-abc");
    }

    private LiberadosYaCatalogScriptParser.ParsedCatalog parse(String catalog, String fichas, String app) {
        return parser.parse(
                URI.create("https://example.test/"),
                URI.create("https://example.test/catalogo.js?v=1"), catalog,
                URI.create("https://example.test/fichas.js?v=2"), fichas,
                URI.create("https://example.test/pricing.js?v=3"), PRICING,
                URI.create("https://example.test/app.js?v=4"), app,
                Instant.parse("2026-01-01T00:00:00Z")
        );
    }
}
