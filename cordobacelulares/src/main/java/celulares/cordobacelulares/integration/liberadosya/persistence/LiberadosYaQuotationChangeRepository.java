package celulares.cordobacelulares.integration.liberadosya.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface LiberadosYaQuotationChangeRepository extends JpaRepository<LiberadosYaQuotationChange, Long> {

    List<LiberadosYaQuotationChange> findByFirstDetectedAtBetweenOrderByFirstDetectedAtDesc(Instant from, Instant to);
}
