package celulares.cordobacelulares.controller;

import celulares.cordobacelulares.dtos.tiendaporte.comparativa.BombaiComparativaResponse;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationResponse;
import celulares.cordobacelulares.integration.liberadosya.dto.LiberadosYaQuotationHistoryResponse;
import celulares.cordobacelulares.integration.liberadosya.service.LiberadosYaQuotationHistoryService;
import celulares.cordobacelulares.integration.liberadosya.service.LiberadosYaQuotationService;
import celulares.cordobacelulares.services.implement.BombaiComparativaService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

@RestController
@RequestMapping("/api/config/bombai")
public class BombaiComparativaController {

    private final BombaiComparativaService comparativaService;
    private final LiberadosYaQuotationService quotationService;
    private final LiberadosYaQuotationHistoryService quotationHistoryService;

    public BombaiComparativaController(
            BombaiComparativaService comparativaService,
            LiberadosYaQuotationService quotationService,
            LiberadosYaQuotationHistoryService quotationHistoryService
    ) {
        this.comparativaService = comparativaService;
        this.quotationService = quotationService;
        this.quotationHistoryService = quotationHistoryService;
    }

    @GetMapping("/comparativa")
    public ResponseEntity<BombaiComparativaResponse> getComparativa() {
        return ResponseEntity.ok(comparativaService.getComparativa());
    }

    @GetMapping("/liberadosya/cotizaciones")
    public ResponseEntity<LiberadosYaQuotationResponse> getLiberadosYaQuotations() {
        return ResponseEntity.ok(quotationService.getQuotations());
    }

    @GetMapping("/liberadosya/cotizaciones/historial")
    public ResponseEntity<LiberadosYaQuotationHistoryResponse> getLiberadosYaQuotationHistory(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        return ResponseEntity.ok(quotationHistoryService.history(from, to));
    }

    @GetMapping(value = "/liberadosya/cotizaciones/historial.csv", produces = "text/csv")
    public ResponseEntity<byte[]> downloadLiberadosYaQuotationHistory(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        LiberadosYaQuotationHistoryResponse history = quotationHistoryService.history(from, to);
        StringBuilder csv = new StringBuilder(
                "observed_at,dolar_billete_ars,dolar_origin,dolar_products,usdt_ars,usdt_origin,usdt_products,source_identifier,update_status,last_valid_at\n"
        );
        history.observations().forEach(value -> csv
                .append(value.observedAt()).append(',')
                .append(value.dolarBillete()).append(',')
                .append(value.dolarBilleteOrigen()).append(',')
                .append(value.dolarBilleteProductCount()).append(',')
                .append(value.usdt()).append(',')
                .append(value.usdtOrigen()).append(',')
                .append(value.usdtProductCount()).append(',')
                .append(value.sourceIdentifier()).append(',')
                .append(value.updateStatus()).append(',')
                .append(value.lastValidAt()).append('\n'));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=liberadosya-cotizaciones.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }
}
