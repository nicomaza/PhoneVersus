package celulares.cordobacelulares.integration.liberadosya.persistence;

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
        name = "liberadosya_quotation_change",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_ly_quotation_change_observation_type",
                columnNames = {"observation_id", "quotation_type"}
        )
)
@Getter
@Setter
@NoArgsConstructor
public class LiberadosYaQuotationChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "observation_id", nullable = false)
    private Long observationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "quotation_type", nullable = false, length = 30)
    private QuotationType quotationType;

    @Column(name = "previous_value", nullable = false, precision = 19, scale = 4)
    private BigDecimal previousValue;

    @Column(name = "new_value", nullable = false, precision = 19, scale = 4)
    private BigDecimal newValue;

    @Column(name = "difference_ars", nullable = false, precision = 19, scale = 4)
    private BigDecimal differenceArs;

    @Column(name = "variation_percent", nullable = false, precision = 19, scale = 6)
    private BigDecimal variationPercent;

    @Column(name = "first_detected_at", nullable = false)
    private Instant firstDetectedAt;

    public enum QuotationType {
        DOLAR_BILLETE,
        USDT
    }
}
