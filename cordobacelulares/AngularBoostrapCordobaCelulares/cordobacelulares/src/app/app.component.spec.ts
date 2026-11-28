import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AppComponent } from './app.component';
import { FrontendVersionService } from './services/frontend-version.service';

describe('AppComponent', () => {
  let versionService: jasmine.SpyObj<FrontendVersionService>;
  let stopVersionCheck: jasmine.Spy;

  beforeEach(async () => {
    stopVersionCheck = jasmine.createSpy('stopVersionCheck');
    versionService = jasmine.createSpyObj<FrontendVersionService>('FrontendVersionService', ['start']);
    versionService.start.and.returnValue(stopVersionCheck);

    await TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [
        provideRouter([]),
        { provide: FrontendVersionService, useValue: versionService }
      ]
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it(`should have the 'cordobacelulares' title`, () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app.title).toEqual('cordobacelulares');
  });

  it('starts and stops the frontend version check with the app lifecycle', () => {
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    expect(versionService.start).toHaveBeenCalledTimes(1);

    fixture.destroy();
    expect(stopVersionCheck).toHaveBeenCalledTimes(1);
  });
});
