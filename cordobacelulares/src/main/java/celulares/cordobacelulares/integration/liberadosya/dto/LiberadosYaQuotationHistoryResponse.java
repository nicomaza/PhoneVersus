package celulares.cordobacelulares.integration.liberadosya.dto;

import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.QuotationOrigin;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.UpdateStatus;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationChange.QuotationType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record LiberadosYaQuotationHistoryResponse(
        Instant from,
        Instant to,
        Instant lastSuccessfulObservationAt,
        List<Observation> observations,
        List<Change> changes
) {

    public record Observation(
            Long id,
            Instant observedAt,
            BigDecimal dolarBillete,
            BigDecimal usdt,
            QuotationOrigin dolarBilleteOrigen,
            QuotationOrigin usdtOrigen,
            int dolarBilleteProductCount,
            int usdtProductCount,
            String sourceIdentifier,
            UpdateStatus updateStatus,
            Instant lastValidAt
    ) {
    }

    public record Change(
            Long id,
            QuotationType quotationType,
            BigDecimal previousValue,
            BigDecimal newValue,
            BigDecimal differenceArs,
            BigDecimal variationPercent,
            Instant firstDetectedAt
    ) {
    }
}
