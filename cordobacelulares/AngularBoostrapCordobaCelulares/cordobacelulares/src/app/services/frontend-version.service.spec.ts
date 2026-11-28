import { TestBed } from '@angular/core/testing';

import { FrontendVersionService } from './frontend-version.service';

describe('FrontendVersionService', () => {
  let service: FrontendVersionService;

  beforeEach(() => {
    TestBed.configureTestingModule({});
    service = TestBed.inject(FrontendVersionService);
    sessionStorage.clear();
  });

  afterEach(() => {
    (service as any).started = false;
    const pendingRetry = (service as any).pendingRetry;
    if (pendingRetry) clearTimeout(pendingRetry);
    sessionStorage.clear();
  });

  it('fetches index without cache and reloads when the published build changes', async () => {
    (service as any).currentSignature = 'main-old12345.js|styles-old12345.css';
    (service as any).lastCheckAt = 0;
    spyOn<any>(service, 'userIsBusy').and.returnValue(false);
    const reloadSpy = spyOn<any>(service, 'reloadPage');
    const fetchSpy = spyOn(window, 'fetch').and.resolveTo(new Response(
      '<!doctype html><html><head><link rel="stylesheet" href="styles-new12345.css"></head>'
      + '<body><script src="main-new12345.js"></script></body></html>',
      { status: 200 }
    ));

    await (service as any).checkForUpdate();

    expect(fetchSpy).toHaveBeenCalledWith(
      jasmine.stringMatching(/index\.html\?version-check=\d+$/),
      { cache: 'no-store' }
    );
    expect(reloadSpy).toHaveBeenCalledTimes(1);
  });

  it('does not reload again for a build already attempted in the same session', async () => {
    const newSignature = 'main-new12345.js|styles-new12345.css';
    sessionStorage.setItem('cc-frontend-reload:' + newSignature, '1');
    (service as any).currentSignature = 'main-old12345.js|styles-old12345.css';
    (service as any).lastCheckAt = 0;
    spyOn<any>(service, 'userIsBusy').and.returnValue(false);
    const reloadSpy = spyOn<any>(service, 'reloadPage');
    spyOn(window, 'fetch').and.resolveTo(new Response(
      '<link rel="stylesheet" href="styles-new12345.css"><script src="main-new12345.js"></script>',
      { status: 200 }
    ));

    await (service as any).checkForUpdate();

    expect(reloadSpy).not.toHaveBeenCalled();
  });

  it('keeps the current application running when the version request fails', async () => {
    (service as any).currentSignature = 'main-old12345.js';
    (service as any).lastCheckAt = 0;
    const reloadSpy = spyOn<any>(service, 'reloadPage');
    spyOn(window, 'fetch').and.rejectWith(new Error('offline'));

    await (service as any).checkForUpdate();

    expect(reloadSpy).not.toHaveBeenCalled();
  });
});
