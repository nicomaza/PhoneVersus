package celulares.cordobacelulares.integration.liberadosya.scraping;

import celulares.cordobacelulares.integration.liberadosya.exception.LiberadosYaIntegrationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiberadosYaPayableAmountsParserTest {

    private final LiberadosYaPayableAmountsParser parser =
            new LiberadosYaPayableAmountsParser(new ObjectMapper());

    @Test
    void readsSevenValuesAndZeroEntriesWithPublishedTransferAndUsdt() {
        LiberadosYaPayableAmountsParser.PayableAmounts result = parser.parse("""
                const lyPayableAmounts = {
                  "ARS":{"0":[0,0,0,0,0,0,0],"95700":[200000,57,57,58,59,300000,200]},
                  "USD":{"0":[0,0,0,0,0,0,0]}
                };
                """);

        assertThat(result.structure()).isEqualTo(LiberadosYaPayableAmountsParser.Structure.SEVEN_VALUES);
        LiberadosYaPayableAmountsParser.Amounts amounts = result.find("ars", new BigDecimal("95700.0"));
        assertThat(amounts.cashArs()).isEqualByComparingTo("200000");
        assertThat(amounts.transferArs()).isEqualByComparingTo("300000");
        assertThat(amounts.dollarCents(false)).isEqualByComparingTo("100");
        assertThat(amounts.transferDollarReferenceCents()).isEqualByComparingTo("100");
        assertThat(amounts.usdtCents(false)).isEqualByComparingTo("200");
        assertThat(result.find("ARS", BigDecimal.ZERO).cashArs()).isZero();
    }

    @Test
    void keepsCompatibilityWithFiveValues() {
        LiberadosYaPayableAmountsParser.PayableAmounts result = parser.parse("""
                const lyPayableAmounts={"ARS":{"10000":[10000,56,57,58,59]}};
                """);

        LiberadosYaPayableAmountsParser.Amounts amounts = result.find("ARS", new BigDecimal("10000"));
        assertThat(result.structure()).isEqualTo(LiberadosYaPayableAmountsParser.Structure.LEGACY_FIVE_VALUES);
        assertThat(amounts.transferArs()).isEqualByComparingTo("10205");
        assertThat(amounts.dollarCents(false)).isEqualByComparingTo("56");
        assertThat(amounts.dollarCents(true)).isEqualByComparingTo("57");
        assertThat(amounts.usdtCents(false)).isEqualByComparingTo("58");
        assertThat(amounts.usdtCents(true)).isEqualByComparingTo("59");
    }

    @Test
    void rejectsMixedStructuresWithAUsefulMessage() {
        assertThatThrownBy(() -> parser.parse("""
                const lyPayableAmounts={"ARS":{"10000":[10000,56,57,58,59],"20000":[20000,11,12,13,14,21000,15]}};
                """))
                .isInstanceOf(LiberadosYaIntegrationException.class)
                .hasMessageContaining("arreglos de 5 y 7 posiciones");
    }
}
