import { ChangeDetectionStrategy, Component, ElementRef, HostListener, input, signal, viewChild } from '@angular/core';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-field-help',
  imports: [OverlayModule],
  template: `<button #button type="button" cdkOverlayOrigin #origin="cdkOverlayOrigin"
      class="help-trigger" [attr.aria-label]="label()" [attr.aria-expanded]="open()"
      [attr.aria-describedby]="open() ? id() : null" aria-haspopup="dialog" (click)="toggle()">?</button>
    <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="origin" [cdkConnectedOverlayOpen]="open()"
      [cdkConnectedOverlayPositions]="positions" [cdkConnectedOverlayViewportMargin]="8"
      [cdkConnectedOverlayPush]="true" [cdkConnectedOverlayFlexibleDimensions]="true"
      (overlayOutsideClick)="close()" (overlayKeydown)="onOverlayKey($event)"
      (positionChange)="below.set($event.connectionPair.originY === 'bottom')" (detach)="open.set(false)">
      <div class="help" [class.below]="below()" role="tooltip" [id]="id()">{{ explanation() }}</div>
    </ng-template>`,
  styles: `
    :host { display: inline-flex; vertical-align: middle; }
    .help-trigger { display:grid;place-items:center;width:28px;height:28px;padding:0;border:1px solid var(--lh-m);border-radius:50%;background:transparent;color:var(--lh-p);font:700 13px/1 system-ui;cursor:pointer; }
    .help-trigger:hover { background:color-mix(in srgb,var(--lh-p) 9%,transparent); }
    .help-trigger:focus-visible { outline:3px solid var(--lh-p);outline-offset:2px; }
    .help { position:relative;max-width:min(220px,calc(100vw - 24px));padding:7px 9px;border:1px solid var(--lh-b);border-radius:7px;background:var(--lh-s);color:var(--lh-t);font:400 12px/1.4 system-ui,sans-serif;box-shadow:0 3px 12px #10284124; }
    .help::after { position:absolute;right:10px;bottom:-5px;width:8px;height:8px;content:'';transform:rotate(45deg);border-right:1px solid var(--lh-b);border-bottom:1px solid var(--lh-b);background:var(--lh-s); }
    .help.below::after { top:-5px;bottom:auto;transform:rotate(225deg); }
    @media (prefers-color-scheme: dark) { :host-context(html[data-theme-mode='system']) .help { box-shadow:0 3px 12px #0008; } }
  `,
})
export class FieldHelp {
  readonly id = input.required<string>();
  readonly label = input.required<string>();
  readonly explanation = input.required<string>();
  protected readonly open = signal(false);
  protected readonly below = signal(false);
  private readonly trigger = viewChild<ElementRef<HTMLButtonElement>>('button');
  protected readonly positions: ConnectedPosition[] = [
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -7 },
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 7 },
  ];
  protected toggle(): void { this.open.update(value => !value); }
  protected close(): void { this.open.set(false); }
  protected onOverlayKey(event: KeyboardEvent): void {
    if (event.key === 'Escape') { event.preventDefault(); this.close(); this.trigger()?.nativeElement.focus(); }
  }
  @HostListener('document:keydown.escape') protected closeOnEscape(): void {
    if (this.open()) { this.close(); this.trigger()?.nativeElement.focus(); }
  }
}
