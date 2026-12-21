package celulares.cordobacelulares.integration.liberadosya.service;

import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationHistoryResponse;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationHistoryResponse.Change;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationHistoryResponse.Observation;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.QuotationOrigin;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.UpdateStatus;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationChange;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationChange.QuotationType;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationChangeRepository;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationDiagnostic;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationDiagnostic.FailureStage;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationDiagnosticRepository;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationObservation;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationObservationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Service
public class LiberadosYaQuotationHistoryService {

    private static final Duration DEFAULT_RANGE = Duration.ofDays(30);
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private final LiberadosYaQuotationObservationRepository observationRepository;
    private final LiberadosYaQuotationChangeRepository changeRepository;
    private final LiberadosYaQuotationDiagnosticRepository diagnosticRepository;

    public LiberadosYaQuotationHistoryService(
            LiberadosYaQuotationObservationRepository observationRepository,
            LiberadosYaQuotationChangeRepository changeRepository,
            LiberadosYaQuotationDiagnosticRepository diagnosticRepository
    ) {
        this.observationRepository = observationRepository;
        this.changeRepository = changeRepository;
        this.diagnosticRepository = diagnosticRepository;
    }

    @Transactional
    public LiberadosYaQuotationObservation recordValidObservation(ValidObservation value) {
        Optional<LiberadosYaQuotationObservation> existing = observationRepository.findByObservationKey(
                value.observationKey()
        );
        if (existing.isPresent()) {
            return existing.get();
        }

        LiberadosYaQuotationObservation previous = observationRepository
                .findFirstByOrderByObservedAtDesc()
                .orElse(null);
        LiberadosYaQuotationObservation observation = new LiberadosYaQuotationObservation();
        observation.setObservedAt(value.observedAt());
        observation.setDolarBillete(value.dolarBillete());
        observation.setUsdt(value.usdt());
        observation.setDolarBilleteOrigin(value.dolarBilleteOrigin());
        observation.setUsdtOrigin(value.usdtOrigin());
        observation.setDolarBilleteSampleCount(value.dolarBilleteSampleCount());
        observation.setUsdtSampleCount(value.usdtSampleCount());
        observation.setSourceIdentifier(value.sourceIdentifier());
        observation.setSourceUrl(value.sourceUrl());
        observation.setUpdateStatus(UpdateStatus.CURRENT);
        observation.setLastValidAt(value.observedAt());
        observation.setObservationKey(value.observationKey());
        observation = observationRepository.save(observation);

        if (previous != null) {
            recordChange(observation, QuotationType.DOLAR_BILLETE,
                    previous.getDolarBillete(), observation.getDolarBillete());
            recordChange(observation, QuotationType.USDT, previous.getUsdt(), observation.getUsdt());
        }
        return observation;
    }

    @Transactional(readOnly = true)
    public Optional<LiberadosYaQuotationObservation> latestObservation() {
        return observationRepository.findFirstByOrderByObservedAtDesc();
    }

    @Transactional(readOnly = true)
    public LiberadosYaQuotationHistoryResponse history(Instant requestedFrom, Instant requestedTo) {
        Instant to = requestedTo == null ? Instant.now() : requestedTo;
        Instant from = requestedFrom == null ? to.minus(DEFAULT_RANGE) : requestedFrom;
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("La fecha desde no puede ser posterior a la fecha hasta");
        }
        List<Observation> observations = observationRepository
                .findByObservedAtBetweenOrderByObservedAtAsc(from, to)
                .stream()
                .map(this::toObservation)
                .toList();
        List<Change> changes = changeRepository
                .findByFirstDetectedAtBetweenOrderByFirstDetectedAtDesc(from, to)
                .stream()
                .map(this::toChange)
                .toList();
        Instant lastSuccessful = observationRepository.findFirstByOrderByObservedAtDesc()
                .map(LiberadosYaQuotationObservation::getObservedAt)
                .orElse(null);
        return new LiberadosYaQuotationHistoryResponse(from, to, lastSuccessful, observations, changes);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDiagnostic(
            Instant attemptedAt,
            FailureStage stage,
            String message,
            Throwable error,
            String sourceIdentifier,
            Instant lastValidAt
    ) {
        LiberadosYaQuotationDiagnostic diagnostic = new LiberadosYaQuotationDiagnostic();
        diagnostic.setAttemptedAt(attemptedAt);
        diagnostic.setFailureStage(stage);
        diagnostic.setMessage(limit(message, 1000));
        diagnostic.setExceptionType(limit(error == null ? "Unknown" : error.getClass().getName(), 200));
        diagnostic.setSourceIdentifier(sourceIdentifier);
        diagnostic.setLastValidAt(lastValidAt);
        diagnosticRepository.save(diagnostic);
    }

    private void recordChange(
            LiberadosYaQuotationObservation observation,
            QuotationType type,
            BigDecimal previous,
            BigDecimal current
    ) {
        if (previous == null || current == null || previous.compareTo(current) == 0) {
            return;
        }
        BigDecimal difference = current.subtract(previous);
        BigDecimal variation = previous.signum() == 0
                ? BigDecimal.ZERO
                : difference.multiply(ONE_HUNDRED).divide(previous, 6, RoundingMode.HALF_UP);
        LiberadosYaQuotationChange change = new LiberadosYaQuotationChange();
        change.setObservationId(observation.getId());
        change.setQuotationType(type);
        change.setPreviousValue(previous);
        change.setNewValue(current);
        change.setDifferenceArs(difference);
        change.setVariationPercent(variation);
        change.setFirstDetectedAt(observation.getObservedAt());
        changeRepository.save(change);
    }

    private Observation toObservation(LiberadosYaQuotationObservation value) {
        return new Observation(
                value.getId(), value.getObservedAt(), value.getDolarBillete(), value.getUsdt(),
                value.getDolarBilleteOrigin(), value.getUsdtOrigin(),
                value.getDolarBilleteSampleCount(), value.getUsdtSampleCount(),
                value.getSourceIdentifier(), value.getUpdateStatus(), value.getLastValidAt()
        );
    }

    private Change toChange(LiberadosYaQuotationChange value) {
        return new Change(
                value.getId(), value.getQuotationType(), value.getPreviousValue(), value.getNewValue(),
                value.getDifferenceArs(), value.getVariationPercent(), value.getFirstDetectedAt()
        );
    }

    private String limit(String value, int maximum) {
        String safe = value == null || value.isBlank() ? "Sin detalle" : value;
        return safe.length() <= maximum ? safe : safe.substring(0, maximum);
    }

    public record ValidObservation(
            Instant observedAt,
            BigDecimal dolarBillete,
            BigDecimal usdt,
            QuotationOrigin dolarBilleteOrigin,
            QuotationOrigin usdtOrigin,
            int dolarBilleteSampleCount,
            int usdtSampleCount,
            String sourceIdentifier,
            String sourceUrl,
            String observationKey
    ) {
    }
}
