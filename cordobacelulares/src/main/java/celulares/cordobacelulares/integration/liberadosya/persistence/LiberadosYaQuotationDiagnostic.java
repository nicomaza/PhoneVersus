package celulares.cordobacelulares.integration.liberadosya.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "liberadosya_quotation_diagnostic")
@Getter
@Setter
@NoArgsConstructor
public class LiberadosYaQuotationDiagnostic {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_stage", nullable = false, length = 30)
    private FailureStage failureStage;

    @Column(name = "message", nullable = false, length = 1000)
    private String message;

    @Column(name = "exception_type", nullable = false, length = 200)
    private String exceptionType;

    @Column(name = "source_identifier", length = 64)
    private String sourceIdentifier;

    @Column(name = "last_valid_at")
    private Instant lastValidAt;

    public enum FailureStage {
        NETWORK,
        CATALOG_EXTRACTION,
        QUOTATION_EXTRACTION,
        PERSISTENCE
    }
}
