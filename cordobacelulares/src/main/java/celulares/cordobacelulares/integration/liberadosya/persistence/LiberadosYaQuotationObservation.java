package celulares.cordobacelulares.integration.liberadosya.persistence;

import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.QuotationOrigin;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.UpdateStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(
        name = "liberadosya_quotation_observation",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_ly_quotation_observation_key",
                columnNames = "observation_key"
        )
)
@Getter
@Setter
@NoArgsConstructor
public class LiberadosYaQuotationObservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "observed_at", nullable = false)
    private Instant observedAt;

    @Column(name = "dolar_billete", nullable = false, precision = 19, scale = 4)
    private BigDecimal dolarBillete;

    @Column(name = "usdt", nullable = false, precision = 19, scale = 4)
    private BigDecimal usdt;

    @Enumerated(EnumType.STRING)
    @Column(name = "dolar_billete_origin", nullable = false, length = 20)
    private QuotationOrigin dolarBilleteOrigin;

    @Enumerated(EnumType.STRING)
    @Column(name = "usdt_origin", nullable = false, length = 20)
    private QuotationOrigin usdtOrigin;

    @Column(name = "dolar_billete_sample_count", nullable = false)
    private int dolarBilleteSampleCount;

    @Column(name = "usdt_sample_count", nullable = false)
    private int usdtSampleCount;

    @Column(name = "source_identifier", nullable = false, length = 64)
    private String sourceIdentifier;

    @Column(name = "source_url", length = 1000)
    private String sourceUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "update_status", nullable = false, length = 20)
    private UpdateStatus updateStatus;

    @Column(name = "last_valid_at", nullable = false)
    private Instant lastValidAt;

    @Column(name = "observation_key", nullable = false, length = 64)
    private String observationKey;
}
