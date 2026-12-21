package celulares.cordobacelulares.integration.liberadosya.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface LiberadosYaQuotationObservationRepository
        extends JpaRepository<LiberadosYaQuotationObservation, Long> {

    Optional<LiberadosYaQuotationObservation> findFirstByOrderByObservedAtDesc();

    Optional<LiberadosYaQuotationObservation> findByObservationKey(String observationKey);

    List<LiberadosYaQuotationObservation> findByObservedAtBetweenOrderByObservedAtAsc(Instant from, Instant to);
}
