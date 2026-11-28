import { DOCUMENT } from '@angular/common';
import { Inject, Injectable } from '@angular/core';

@Injectable({ providedIn: 'root' })
export class FrontendVersionService {
  private static readonly MIN_CHECK_INTERVAL_MS = 60_000;
  private static readonly IDLE_BEFORE_RELOAD_MS = 3_000;
  private static readonly PENDING_RETRY_MS = 15_000;
  private static readonly RELOAD_KEY_PREFIX = 'cc-frontend-reload:';

  private currentSignature = '';
  private pendingSignature = '';
  private lastCheckAt = 0;
  private lastInteractionAt = 0;
  private wasHidden = false;
  private started = false;
  private pendingRetry?: ReturnType<typeof setTimeout>;

  constructor(@Inject(DOCUMENT) private readonly document: Document) { }

  start(): () => void {
    if (this.started) return () => undefined;
    this.started = true;
    this.currentSignature = this.buildSignature(this.document, this.document.baseURI);
    this.clearCompletedReloadMarker();

    const visibilityHandler = (): void => {
      if (this.document.visibilityState === 'hidden') {
        this.wasHidden = true;
        return;
      }
      if (this.wasHidden) {
        this.wasHidden = false;
        void this.checkForUpdate();
      }
    };
    const pageShowHandler = (event: PageTransitionEvent): void => {
      if (event.persisted) void this.checkForUpdate();
    };
    const interactionHandler = (): void => {
      this.lastInteractionAt = Date.now();
    };

    this.document.addEventListener('visibilitychange', visibilityHandler);
    this.document.addEventListener('pointerdown', interactionHandler, { passive: true });
    this.document.addEventListener('keydown', interactionHandler, { passive: true });
    this.document.addEventListener('input', interactionHandler, { passive: true });
    window.addEventListener('scroll', interactionHandler, { passive: true });
    window.addEventListener('pageshow', pageShowHandler);

    return () => {
      this.started = false;
      this.document.removeEventListener('visibilitychange', visibilityHandler);
      this.document.removeEventListener('pointerdown', interactionHandler);
      this.document.removeEventListener('keydown', interactionHandler);
      this.document.removeEventListener('input', interactionHandler);
      window.removeEventListener('scroll', interactionHandler);
      window.removeEventListener('pageshow', pageShowHandler);
      if (this.pendingRetry) clearTimeout(this.pendingRetry);
      this.pendingRetry = undefined;
    };
  }

  private async checkForUpdate(): Promise<void> {
    const now = Date.now();
    if (now - this.lastCheckAt < FrontendVersionService.MIN_CHECK_INTERVAL_MS) return;
    this.lastCheckAt = now;

    try {
      const indexUrl = new URL('index.html', this.document.baseURI);
      indexUrl.searchParams.set('version-check', String(now));
      const response = await fetch(indexUrl.toString(), { cache: 'no-store' });
      if (!response.ok) return;

      const html = await response.text();
      const parsed = new DOMParser().parseFromString(html, 'text/html');
      const publishedSignature = this.buildSignature(parsed, indexUrl.toString());
      if (!publishedSignature) return;
      if (!this.currentSignature) {
        this.currentSignature = publishedSignature;
        return;
      }
      if (publishedSignature === this.currentSignature) return;

      this.pendingSignature = publishedSignature;
      this.tryReloadWhenSafe();
    } catch {
      // La aplicacion actual sigue disponible si falla la comprobacion.
    }
  }

  private tryReloadWhenSafe(): void {
    if (!this.pendingSignature || this.reloadAlreadyAttempted(this.pendingSignature)) return;
    if (this.userIsBusy()) {
      if (this.pendingRetry) clearTimeout(this.pendingRetry);
      this.pendingRetry = setTimeout(() => {
        this.pendingRetry = undefined;
        this.tryReloadWhenSafe();
      }, FrontendVersionService.PENDING_RETRY_MS);
      return;
    }

    try {
      sessionStorage.setItem(
        FrontendVersionService.RELOAD_KEY_PREFIX + this.pendingSignature,
        '1'
      );
    } catch {
      // El almacenamiento puede estar deshabilitado; la recarga sigue siendo segura.
    }
    this.reloadPage();
  }

  private userIsBusy(): boolean {
    if (this.document.visibilityState !== 'visible') return true;
    if (Date.now() - this.lastInteractionAt < FrontendVersionService.IDLE_BEFORE_RELOAD_MS) return true;
    if (this.document.querySelector('.modal.show, [role="dialog"][aria-modal="true"], .swal2-container')) {
      return true;
    }

    const active = this.document.activeElement;
    if (active instanceof HTMLInputElement || active instanceof HTMLTextAreaElement
        || active instanceof HTMLSelectElement
        || active?.getAttribute('contenteditable') === 'true') {
      return true;
    }

    return Array.from(this.document.querySelectorAll<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>(
      'input, textarea, select'
    )).some(control => this.controlHasUserData(control));
  }

  private controlHasUserData(control: HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement): boolean {
    if (control.classList.contains('ng-pristine')) return false;
    if (control instanceof HTMLSelectElement) {
      const defaultIndex = Array.from(control.options).findIndex(option => option.defaultSelected);
      return control.selectedIndex !== (defaultIndex >= 0 ? defaultIndex : 0);
    }
    if (control instanceof HTMLInputElement && (control.type === 'checkbox' || control.type === 'radio')) {
      return control.checked !== control.defaultChecked;
    }
    if (control instanceof HTMLInputElement
        && ['hidden', 'button', 'submit', 'reset', 'image', 'file'].includes(control.type)) {
      return false;
    }
    return control.value !== control.defaultValue;
  }

  private buildSignature(root: ParentNode, baseUrl: string): string {
    const assets = [
      ...Array.from(root.querySelectorAll<HTMLScriptElement>('script[src]')).map(element => element.getAttribute('src') || element.src || ''),
      ...Array.from(root.querySelectorAll<HTMLLinkElement>('link[rel="stylesheet"][href]')).map(element => element.getAttribute('href') || element.href || '')
    ].map(asset => {
      try {
        return new URL(asset, baseUrl).pathname.split('/').pop() ?? '';
      } catch {
        return '';
      }
    }).filter(asset => /^(?:main|styles|polyfills|scripts|runtime)(?:-[a-z0-9]+)?\.(?:js|css)$/i.test(asset));

    return Array.from(new Set(assets)).sort().join('|');
  }

  private reloadAlreadyAttempted(signature: string): boolean {
    try {
      return sessionStorage.getItem(FrontendVersionService.RELOAD_KEY_PREFIX + signature) === '1';
    } catch {
      return false;
    }
  }

  private clearCompletedReloadMarker(): void {
    if (!this.currentSignature) return;
    try {
      sessionStorage.removeItem(FrontendVersionService.RELOAD_KEY_PREFIX + this.currentSignature);
    } catch {
      // Sin almacenamiento, no hay marcador para limpiar.
    }
  }

  private reloadPage(): void {
    window.location.reload();
  }
}
