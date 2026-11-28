import { Component, OnDestroy } from '@angular/core';
import { ActivatedRouteSnapshot, NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { HeaderComponent } from "./header/header.component";
import { FooterComponent } from "./footer/footer.component";
import { HttpClientModule } from '@angular/common/http';
import { CommonModule } from '@angular/common';
import { filter } from 'rxjs';
import { FrontendVersionService } from './services/frontend-version.service';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [RouterOutlet, HeaderComponent, FooterComponent, HttpClientModule, CommonModule],
  templateUrl: './app.component.html',
  styleUrl: './app.component.css'
})
export class AppComponent implements OnDestroy {
  title = 'cordobacelulares';


  showHeaderFooter = true;

  private readonly stopVersionCheck: () => void;

  constructor(private router: Router, frontendVersionService: FrontendVersionService) {
    this.stopVersionCheck = frontendVersionService.start();
    this.router.events
      .pipe(filter((event): event is NavigationEnd => event instanceof NavigationEnd))
      .subscribe(() => {
        this.showHeaderFooter = !this.routeHidesPublicLayout(this.router.routerState.snapshot.root);
      });
  }

  ngOnDestroy(): void {
    this.stopVersionCheck();
  }

  private routeHidesPublicLayout(route: ActivatedRouteSnapshot): boolean {
    let current: ActivatedRouteSnapshot | null = route;
    while (current) {
      if (current.data['hidePublicLayout'] === true) {
        return true;
      }
      current = current.firstChild;
    }
    return false;
  }
}
