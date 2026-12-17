import { ChangeDetectionStrategy, Component, computed, inject, signal, viewChild } from '@angular/core';
import { GuessHistoryComponent } from './components/guess-history.component';
import { GuessInputComponent } from './components/guess-input.component';
import { IntroComponent } from './components/intro.component';
import { KickoffComponent } from './components/kickoff.component';
import { PitchComponent } from './components/pitch.component';
import { RevealScreenComponent } from './components/reveal-screen.component';
import { SubsStripComponent } from './components/subs-strip.component';
import { PlayerOption } from './api/models';
import { GUESSES, GUESS_MS, GameStore } from './state/game-store';
import { headline, isAllTime, matchLine } from './state/view';

@Component({
  selector: 'app-root',
  imports: [IntroComponent, KickoffComponent, PitchComponent, SubsStripComponent, GuessInputComponent, GuessHistoryComponent,
            RevealScreenComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  protected readonly store = inject(GameStore);
  protected readonly GUESSES = GUESSES;
  protected readonly GUESS_MS = GUESS_MS;

  protected readonly draft = signal('');
  private readonly guessInput = viewChild(GuessInputComponent);

  protected readonly number = computed(() => this.store.reveal()?.puzzleNumber ?? this.store.puzzle()?.number);
  /** Title "TEAMSHEET #7: Argentina". */
  protected readonly team = computed(() => this.store.reveal()?.team ?? this.store.puzzle()?.team ?? '');
  /** Line under the title: "World Cup Final · 18 Dec 2022" (or "All-time XI"). */
  protected readonly matchLine = computed(() => {
    const m = this.store.reveal() ?? this.store.puzzle();
    return m ? matchLine(m) : '';
  });
  protected readonly revealScore = computed(() => {
    const r = this.store.reveal();
    if (!r) return '';
    const h = headline(r);
    return h.note ? `${h.main} (${h.note})` : h.main;
  });

  /** "Chelsea 1–1 Bayern Munich" + note "aet, 4–3 pens" (shown smaller), or an all-time XI's basis. */
  protected readonly score = computed(() => {
    const p = this.store.puzzle();
    return p ? headline(p) : { main: '', note: '' };
  });
  protected readonly allTime = computed(() => {
    const p = this.store.puzzle();
    return p ? isAllTime(p) : false;
  });

  constructor() {
    void this.store.init();
  }

  /** Enter / Submit: exact full name -> guessed; otherwise up to 3 "Did you mean" options appear (no guess used). */
  protected async guess(text: string): Promise<void> {
    const result = await this.store.submitText(text);
    if (result) {
      this.draft.set('');
      this.guessInput()?.focus();
    } else if (this.store.suggestions().length) {
      this.guessInput()?.focusSuggestion();
    } else {
      this.guessInput()?.select(); // not found: keep the text so they can fix it
    }
  }

  protected async pickSuggestion(option: PlayerOption): Promise<void> {
    const result = await this.store.pickSuggestion(option);
    if (result) this.draft.set('');
    this.guessInput()?.focus();
  }

  protected retry(): void {
    void this.store.init();
  }
}
