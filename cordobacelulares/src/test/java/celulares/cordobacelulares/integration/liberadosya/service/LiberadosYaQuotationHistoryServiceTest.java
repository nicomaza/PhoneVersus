package celulares.cordobacelulares.integration.liberadosya.service;

import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse.QuotationOrigin;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationChangeRepository;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationDiagnosticRepository;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationObservation;
import celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationObservationRepository;
import celulares.cordobacelulares.integration.liberadosya.service.LiberadosYaQuotationHistoryService.ValidObservation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LiberadosYaQuotationHistoryServiceTest {

    private LiberadosYaQuotationObservationRepository observations;
    private LiberadosYaQuotationChangeRepository changes;
    private LiberadosYaQuotationHistoryService service;

    @BeforeEach
    void setUp() {
        observations = mock(LiberadosYaQuotationObservationRepository.class);
        changes = mock(LiberadosYaQuotationChangeRepository.class);
        AtomicLong ids = new AtomicLong(1);
        when(observations.save(any())).thenAnswer(invocation -> {
            LiberadosYaQuotationObservation value = invocation.getArgument(0);
            value.setId(ids.getAndIncrement());
            return value;
        });
        service = new LiberadosYaQuotationHistoryService(
                observations,
                changes,
                mock(LiberadosYaQuotationDiagnosticRepository.class)
        );
    }

    @Test
    void recordsBothChangesWithDifferenceAndDetectionTime() {
        LiberadosYaQuotationObservation previous = observation("1700", "1750");
        when(observations.findByObservationKey("key-2")).thenReturn(Optional.empty());
        when(observations.findFirstByOrderByObservedAtDesc()).thenReturn(Optional.of(previous));
        Instant detectedAt = Instant.parse("2026-12-16T12:00:00Z");

        service.recordValidObservation(valid(detectedAt, "1720", "1740", "key-2"));

        ArgumentCaptor<celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationChange> captor =
                ArgumentCaptor.forClass(celulares.cordobacelulares.integration.liberadosya.persistence.LiberadosYaQuotationChange.class);
        verify(changes, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(change -> assertThat(change.getFirstDetectedAt()).isEqualTo(detectedAt));
        assertThat(captor.getAllValues().get(0).getDifferenceArs()).isEqualByComparingTo("20");
        assertThat(captor.getAllValues().get(1).getDifferenceArs()).isEqualByComparingTo("-10");
    }

    @Test
    void doesNotCreateChangesWhenValuesStayEqual() {
        when(observations.findByObservationKey("key-2")).thenReturn(Optional.empty());
        when(observations.findFirstByOrderByObservedAtDesc()).thenReturn(Optional.of(observation("1700", "1750")));

        service.recordValidObservation(valid(Instant.parse("2026-12-16T12:00:00Z"), "1700", "1750", "key-2"));

        verify(changes, never()).save(any());
    }

    @Test
    void ignoresRetryWithSameObservationKey() {
        LiberadosYaQuotationObservation existing = observation("1700", "1750");
        when(observations.findByObservationKey("same-key")).thenReturn(Optional.of(existing));

        LiberadosYaQuotationObservation result = service.recordValidObservation(
                valid(Instant.parse("2026-12-16T12:00:00Z"), "1700", "1750", "same-key")
        );

        assertThat(result).isSameAs(existing);
        verify(observations, never()).save(any());
        verify(changes, never()).save(any());
    }

    private ValidObservation valid(Instant at, String dollar, String usdt, String key) {
        return new ValidObservation(
                at, new BigDecimal(dollar), new BigDecimal(usdt),
                QuotationOrigin.ESTIMADA, QuotationOrigin.ESTIMADA,
                8, 8, "source", "https://example.test/app.js", key
        );
    }

    private LiberadosYaQuotationObservation observation(String dollar, String usdt) {
        LiberadosYaQuotationObservation value = new LiberadosYaQuotationObservation();
        value.setId(10L);
        value.setDolarBillete(new BigDecimal(dollar));
        value.setUsdt(new BigDecimal(usdt));
        return value;
    }
}
