import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { FormBuilder, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { AdminConfigHttpError, AdminConfigService } from '../services/admin-config.service';
import {
  ApiDateValue,
  LiberadosYaMarkupByTransferScheme,
  LiberadosYaQuotationHistoryResponse,
  LiberadosYaQuotationOrigin,
  LiberadosYaQuotationType,
  LiberadosYaQuotationResponse,
  PriceConfigurationRequest,
  PriceConfigurationResponse
} from '../models/admin-config.models';

type PriceConfigurationField = keyof PriceConfigurationRequest;

@Component({
  selector: 'app-quotations-admin',
  standalone: true,
  imports: [CommonModule, FormsModule, ReactiveFormsModule],
  templateUrl: './quotations-admin.component.html',
  styleUrl: './quotations-admin.component.css'
})
export class QuotationsAdminComponent implements OnInit {
  configuration: PriceConfigurationResponse | null = null;
  competition: LiberadosYaQuotationResponse | null = null;
  history: LiberadosYaQuotationHistoryResponse | null = null;
  loading = false;
  competitionLoading = false;
  historyLoading = false;
  saving = false;
  error = '';
  competitionError = '';
  historyError = '';
  success = '';
  confirmDelete = false;
  historyFrom = this.dateInputValue(new Date(Date.now() - 30 * 24 * 60 * 60 * 1000));
  historyTo = this.dateInputValue(new Date());

  readonly form = this.formBuilder.nonNullable.group({
    dolarBillete: [0, [Validators.required, Validators.min(0.01)]],
    usdt: [0, [Validators.required, Validators.min(0.01)]],
    transferenciaBancaria: [0, [Validators.required, Validators.min(0)]],
    tarjeta1Pago: this.formBuilder.control<number | null>(null, [Validators.min(0)]),
    qr1Pago: this.formBuilder.control<number | null>(null, [Validators.min(0)]),
    planZ3Pagos: this.formBuilder.control<number | null>(null, [Validators.min(0)]),
    tarjeta3Pagos: [0, [Validators.required, Validators.min(0)]],
    tarjeta6Pagos: [0, [Validators.required, Validators.min(0)]],
    tarjeta12Pagos: [0, [Validators.required, Validators.min(0)]]
  });

  constructor(
    private formBuilder: FormBuilder,
    private adminConfigService: AdminConfigService
  ) { }

  ngOnInit(): void {
    this.loadConfiguration();
    this.loadCompetition();
    this.loadHistory();
  }

  loadHistory(): void {
    this.historyLoading = true;
    this.historyError = '';
    this.adminConfigService.getLiberadosYaQuotationHistory(
      this.filterInstant(this.historyFrom, false),
      this.filterInstant(this.historyTo, true)
    ).subscribe({
      next: history => {
        this.history = history;
      },
      error: (error: Error) => {
        this.historyError = error.message;
        this.historyLoading = false;
      },
      complete: () => {
        this.historyLoading = false;
      }
    });
  }

  downloadHistory(): void {
    this.adminConfigService.downloadLiberadosYaQuotationHistory(
      this.filterInstant(this.historyFrom, false),
      this.filterInstant(this.historyTo, true)
    ).subscribe({
      next: blob => {
        const url = URL.createObjectURL(blob);
        const anchor = document.createElement('a');
        anchor.href = url;
        anchor.download = 'liberadosya-cotizaciones.csv';
        anchor.click();
        URL.revokeObjectURL(url);
      },
      error: (error: Error) => {
        this.historyError = error.message;
      }
    });
  }

  loadCompetition(): void {
    this.competitionLoading = true;
    this.competitionError = '';
    this.adminConfigService.getLiberadosYaQuotations().subscribe({
      next: competition => {
        this.competition = competition;
        if (competition.updateStatus === 'UNAVAILABLE') {
          this.competitionError = competition.errorMessage || 'No hay cotizaciones disponibles de LiberadosYa.';
        }
      },
      error: (error: Error) => {
        this.competition = null;
        this.competitionError = error.message;
        this.competitionLoading = false;
      },
      complete: () => {
        this.competitionLoading = false;
      }
    });
  }

  loadConfiguration(): void {
    this.loading = true;
    this.error = '';
    this.adminConfigService.getPriceConfiguration().subscribe({
      next: configuration => {
        this.configuration = configuration;
        this.form.setValue({
          dolarBillete: this.toNumber(configuration.dolarBillete),
          usdt: this.toNumber(configuration.usdt),
          transferenciaBancaria: this.toNumber(configuration.transferenciaBancaria),
          tarjeta1Pago: this.toNullableNumber(configuration.tarjeta1Pago),
          qr1Pago: this.toNullableNumber(configuration.qr1Pago),
          planZ3Pagos: this.toNullableNumber(configuration.planZ3Pagos),
          tarjeta3Pagos: this.toNumber(configuration.tarjeta3Pagos),
          tarjeta6Pagos: this.toNumber(configuration.tarjeta6Pagos),
          tarjeta12Pagos: this.toNumber(configuration.tarjeta12Pagos)
        });
      },
      error: (error: Error) => {
        if (error instanceof AdminConfigHttpError && error.status === 404) {
          this.configuration = null;
          this.loading = false;
          this.form.reset({
            dolarBillete: 0,
            usdt: 0,
            transferenciaBancaria: 0,
            tarjeta1Pago: null,
            qr1Pago: null,
            planZ3Pagos: null,
            tarjeta3Pagos: 0,
            tarjeta6Pagos: 0,
            tarjeta12Pagos: 0
          });
          return;
        }
        this.error = error.message;
        this.loading = false;
      },
      complete: () => {
        this.loading = false;
      }
    });
  }

  save(): void {
    if (this.form.invalid || this.saving) {
      this.form.markAllAsTouched();
      return;
    }

    const request = this.toRequest();
    this.saving = true;
    this.error = '';
    this.success = '';

    const operation = this.configuration
      ? this.adminConfigService.updatePriceConfiguration(request)
      : this.adminConfigService.createPriceConfiguration(request);

    operation.subscribe({
      next: configuration => {
        this.configuration = configuration;
        this.success = 'Cotizaciones guardadas.';
        this.form.markAsPristine();
      },
      error: (error: Error) => {
        this.error = error.message;
        this.saving = false;
      },
      complete: () => {
        this.saving = false;
      }
    });
  }

  askDelete(): void {
    this.confirmDelete = true;
  }

  cancelDelete(): void {
    this.confirmDelete = false;
  }

  deleteConfiguration(): void {
    if (this.saving) {
      return;
    }
    this.saving = true;
    this.error = '';
    this.success = '';
    this.adminConfigService.deletePriceConfiguration().subscribe({
      next: () => {
        this.configuration = null;
        this.confirmDelete = false;
        this.success = 'Configuracion eliminada.';
        this.form.reset({
          dolarBillete: 0,
          usdt: 0,
          transferenciaBancaria: 0,
          tarjeta1Pago: null,
          qr1Pago: null,
          planZ3Pagos: null,
          tarjeta3Pagos: 0,
          tarjeta6Pagos: 0,
          tarjeta12Pagos: 0
        });
      },
      error: (error: Error) => {
        this.error = error.message;
        this.saving = false;
      },
      complete: () => {
        this.saving = false;
      }
    });
  }

  controlInvalid(field: PriceConfigurationField): boolean {
    const control = this.form.controls[field];
    return control.invalid && (control.dirty || control.touched);
  }

  formatMoney(value: number | null | undefined): string {
    if (value === null || value === undefined || Number.isNaN(value)) {
      return '—';
    }
    return new Intl.NumberFormat('es-AR', {
      style: 'currency',
      currency: 'ARS',
      maximumFractionDigits: 2
    }).format(value);
  }

  formatPercent(value: number | null | undefined): string {
    if (value === null || value === undefined || Number.isNaN(value)) {
      return '—';
    }
    return `${new Intl.NumberFormat('es-AR', {
      minimumFractionDigits: 0,
      maximumFractionDigits: 4
    }).format(value)}%`;
  }

  formatDate(value: ApiDateValue | undefined): string {
    if (value === null || value === undefined || value === '') {
      return '—';
    }
    const numericValue = typeof value === 'string' && /^\d+(?:\.\d+)?$/.test(value.trim())
      ? Number(value)
      : value;
    const dateValue = typeof numericValue === 'number' && numericValue < 1_000_000_000_000
      ? numericValue * 1000
      : numericValue;
    const date = new Date(dateValue);
    return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString('es-AR');
  }

  hasMarkup(markup: LiberadosYaMarkupByTransferScheme | null | undefined): boolean {
    return (markup?.general !== null && markup?.general !== undefined)
      || (markup?.net7Net10 !== null && markup?.net7Net10 !== undefined);
  }

  chartPath(field: 'dolarBillete' | 'usdt'): string {
    const observations = this.history?.observations ?? [];
    if (observations.length === 0) {
      return '';
    }
    const allValues = observations.flatMap(value => [value.dolarBillete, value.usdt]);
    const minimum = Math.min(...allValues);
    const maximum = Math.max(...allValues);
    const range = Math.max(maximum - minimum, 1);
    return observations.map((value, index) => {
      const x = observations.length === 1 ? 400 : 30 + (index * 740 / (observations.length - 1));
      const y = 210 - ((value[field] - minimum) * 180 / range);
      return `${index === 0 ? 'M' : 'L'} ${x.toFixed(2)} ${y.toFixed(2)}`;
    }).join(' ');
  }

  quotationLabel(type: LiberadosYaQuotationType): string {
    return type === 'DOLAR_BILLETE' ? 'Dólar billete' : 'USDT';
  }

  originLabel(origin: LiberadosYaQuotationOrigin): string {
    return origin === 'PUBLICADA' ? 'Publicada' : origin === 'ESTIMADA' ? 'Estimada' : 'No disponible';
  }

  formatSignedMoney(value: number): string {
    const formatted = this.formatMoney(Math.abs(value));
    return `${value >= 0 ? '+' : '-'}${formatted}`;
  }

  private toRequest(): PriceConfigurationRequest {
    const raw = this.form.getRawValue();
    return {
      dolarBillete: raw.dolarBillete,
      usdt: raw.usdt,
      transferenciaBancaria: raw.transferenciaBancaria,
      tarjeta1Pago: raw.tarjeta1Pago,
      qr1Pago: raw.qr1Pago,
      planZ3Pagos: raw.planZ3Pagos,
      tarjeta3Pagos: raw.tarjeta3Pagos,
      tarjeta6Pagos: raw.tarjeta6Pagos,
      tarjeta12Pagos: raw.tarjeta12Pagos
    };
  }

  private filterInstant(value: string, endOfDay: boolean): string | undefined {
    if (!value) {
      return undefined;
    }
    const date = new Date(`${value}T${endOfDay ? '23:59:59.999' : '00:00:00.000'}`);
    return Number.isNaN(date.getTime()) ? undefined : date.toISOString();
  }

  private dateInputValue(value: Date): string {
    const local = new Date(value.getTime() - value.getTimezoneOffset() * 60_000);
    return local.toISOString().slice(0, 10);
  }

  private toNumber(value: number | null): number {
    if (value === null || Number.isNaN(value)) {
      return 0;
    }
    return value;
  }

  private toNullableNumber(value: number | null): number | null {
    return value === null || Number.isNaN(value) ? null : value;
  }
}
