import { ChangeDetectionStrategy, Component, ElementRef, afterNextRender, input, output, signal, viewChild } from '@angular/core';

/**
 * Start screen. Shown before anything about today's match is loaded, so the team stays hidden and the
 * guess clock can't start until the player taps Start (and the kickoff transition has played).
 */
@Component({
  selector: 'app-intro',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="intro" aria-labelledby="intro-title">
      <div class="brand">
        <h1 id="intro-title" class="wordmark">TEAMSHEET</h1>
        @if (number()) {
          <span class="num">#{{ number() }}</span>
        }
      </div>
      <p class="tagline">The daily football lineup quiz</p>

      <!-- The pitch fills the space between the title and the buttons and sits in its middle (no big gap on tall phones) -->
      <div class="hero">
      <svg class="pitch" viewBox="0 0 200 270" role="img" aria-label="Teamsheet: a football pitch with three players highlighted">
        <rect x="4" y="4" width="192" height="262" rx="14" fill="var(--pitch)" />
        <g fill="none" stroke="rgba(242,244,241,0.35)" stroke-width="1.5">
          <rect x="16" y="16" width="168" height="238" rx="2" />
          <line x1="16" y1="135" x2="184" y2="135" />
          <circle cx="100" cy="135" r="24" />
          <rect x="58" y="16" width="84" height="32" />
          <rect x="58" y="222" width="84" height="32" />
        </g>
        <g fill="rgba(14,26,20,0.15)" stroke="rgba(242,244,241,0.6)" stroke-width="1.6" stroke-dasharray="3 3">
          @for (p of empty; track $index) {
            <circle [attr.cx]="p[0]" [attr.cy]="p[1]" r="9" />
          }
        </g>
        <g fill="var(--accent)">
          @for (p of lit; track $index) {
            <circle class="lit" [attr.cx]="p[0]" [attr.cy]="p[1]" r="10" [style.animation-delay.ms]="$index * 180" />
          }
        </g>
      </svg>
      </div>

      <dialog #help class="help" aria-labelledby="help-title" (click)="backdropClose($event)" (close)="helpOpen.set(false)">
        <h2 id="help-title">How to play</h2>
        @if (helpOpen()) {
          <ol class="rules">
            @for (r of rules; track r.icon) {
              <li [style.animation-delay.ms]="300 + $index * 700"><span class="icon" aria-hidden="true">{{ r.icon }}</span>{{ r.text }}</li>
            }
          </ol>
        }
        <button type="button" class="btn-primary close" (click)="closeHelp()">Got it</button>
      </dialog>

      <!-- Streak, How to play and Start stay together at the bottom (no gap between the two buttons) -->
      <div class="actions">
        @if (streak() > 1) {
          <p class="streak">🔥 {{ streak() }}-day streak. Keep it going</p>
        }
        <button type="button" class="btn-ghost how" (click)="openHelp()" aria-haspopup="dialog">How to play</button>
        <button #startBtn type="button" class="btn-primary start" [disabled]="busy()" (click)="start.emit()">
          {{ busy() ? 'Loading…' : 'Start' }}
        </button>
      </div>
    </section>
  `,
  styles: `
    :host { display: flex; flex: 1; }
    .intro {
      flex: 1;
      display: flex;
      flex-direction: column;
      align-items: center;
      text-align: center;
      gap: 14px;
      padding: 4px 0 4px;
    }
    .brand { display: flex; align-items: baseline; gap: 10px; margin-top: 8px; }
    .wordmark {
      font-size: clamp(40px, 13vw, 56px);
      font-weight: 700;
      letter-spacing: -0.02em;
      line-height: 1;
    }
    .num { font-family: var(--font-head); font-size: 22px; font-weight: 600; color: var(--accent); }
    .tagline { margin: -6px 0 0; color: var(--muted); font-size: 16px; }
    .hero {
      flex: 1;                 /* takes all the height between the tagline and the buttons... */
      width: 100%;
      display: flex;
      align-items: center;     /* ...and centres the pitch in it */
      justify-content: center;
    }
    /* grows on tall phones (30% of the screen height), never wider than 64% of the width */
    .pitch { width: min(64vw, 280px, 30dvh); height: auto; filter: drop-shadow(0 10px 24px rgba(0,0,0,0.35)); }
    .lit { transform-box: fill-box; transform-origin: center; animation: pop 600ms cubic-bezier(.2,1.4,.4,1) both; }
    @keyframes pop { 0% { transform: scale(0); } 70% { transform: scale(1.2); } 100% { transform: scale(1); } }
    .how { width: 100%; max-width: 360px; min-height: 48px; font-size: 17px; }
    .help {
      background: var(--panel);
      color: var(--text);
      border: 1px solid var(--border);
      border-radius: 18px;
      padding: 22px;
      width: min(92vw, 380px);
    }
    .help::backdrop { background: rgba(0, 0, 0, 0.6); }
    .help h2 { font-size: 22px; margin: 0 0 14px; }
    .rules {
      list-style: none;
      margin: 0 0 18px;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: 10px;
      text-align: left;
      font-size: 16px;
    }
    .rules li {
      display: flex;
      gap: 12px;
      align-items: flex-start;
      background: var(--bg);
      border-radius: 12px;
      padding: 12px 14px;
      opacity: 0;
      animation: reveal 500ms ease-out forwards;
    }
    .icon { font-size: 20px; line-height: 1.2; }
    .close { width: 100%; min-height: 48px; }
    @keyframes reveal { from { opacity: 0; transform: translateY(8px); } to { opacity: 1; transform: none; } }
    @media (prefers-reduced-motion: reduce) { .rules li { animation-duration: 1ms; animation-delay: 0ms !important; } }
    .streak { margin: 0; color: var(--accent); font-weight: 600; }
    .actions {
      width: 100%;
      max-width: 360px;
      display: flex;
      flex-direction: column;
      align-items: stretch;
      gap: 20px;               /* clear space between How to play and Start, but kept together at the bottom */
    }
    .streak { text-align: center; }
    .start { width: 100%; min-height: 56px; font-size: 19px; }
  `,
})
export class IntroComponent {
  readonly number = input<number | null>(null);
  readonly streak = input(0);
  readonly busy = input(false);
  readonly start = output<void>();

  /** Decorative only (a generic 4-3-3), not today's formation, so it gives nothing away. */
  protected readonly empty: [number, number][] = [
    [100, 240], [160, 200], [125, 206], [40, 200], [145, 150], [55, 150], [160, 92], [40, 92],
  ];
  protected readonly lit: [number, number][] = [[75, 206], [100, 160], [100, 70]]; // 8 + 3 = 11

  /** Shown one by one in the "How to play" overlay. */
  protected readonly rules = [
    { icon: '⚽', text: 'Name 3 players from one famous match lineup' },
    { icon: '⏱️', text: '1 minute per guess. The clock starts after kick-off' },
    { icon: '💎', text: 'Rarer picks score more. Subs who came on score an additional +15' },
  ];
  protected readonly helpOpen = signal(false);

  private readonly startBtn = viewChild.required<ElementRef<HTMLButtonElement>>('startBtn');
  private readonly help = viewChild.required<ElementRef<HTMLDialogElement>>('help');

  openHelp(): void {
    this.helpOpen.set(true);   // re-renders the list, so the rules animate in each time it opens
    this.help().nativeElement.showModal();
  }

  closeHelp(): void {
    this.help().nativeElement.close();
  }

  protected backdropClose(e: MouseEvent): void {
    if (e.target === this.help().nativeElement) this.closeHelp();
  }

  constructor() {
    afterNextRender(() => this.startBtn().nativeElement.focus());
  }
}
