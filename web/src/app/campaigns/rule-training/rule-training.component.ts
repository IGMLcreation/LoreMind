import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import {
  LucideAngularModule, ArrowLeft, ArrowRight, BookOpen, Check, ExternalLink, GraduationCap, RotateCcw, Sparkles
} from 'lucide-angular';
import { Subscription } from 'rxjs';
import {
  RuleDrill, RuleDrillReview, RuleDrillSeries, RuleTrainingAdventure, RuleTrainingOptions, RuleTrainingSection
} from '../../services/rule-training.model';
import { RuleTrainingService } from '../../services/rule-training.service';
import {
  DrillOutcome, MAX_TRAINING_SCENES, SectionState, TrainingProgress, exceedsBudget, orderByPriority,
  readProgress, recordOutcome, sectionState, suggestedTitles, writeProgress
} from './rule-training.util';

type Phase = 'loading' | 'loadFailed' | 'noSystem' | 'noRules' | 'setup' | 'preparing' | 'drill' | 'summary';

/** Une situation de la série en cours, et ce que le MJ en a fait. */
interface DrillState {
  drill: RuleDrill;
  answer: string;
  revealed: boolean;
  outcome: DrillOutcome | null;
  comparing: boolean;
  compareFailed: boolean;
  compareError: string;
  review: RuleDrillReview | null;
}

/** Nombre de situations déjà posées rappelées à l'IA pour qu'elle en propose d'autres. */
const MAX_AVOIDED = 10;

/**
 * Entraînement aux règles : le MJ choisit des scènes et des sections de règles, l'IA en tire
 * une série de situations (un seul appel), il tranche chacune de mémoire puis lit le passage
 * de ses règles qui s'applique. La comparaison de sa réponse écrite est facultative.
 *
 * Rien n'est enregistré dans la campagne : la progression par section vit dans le navigateur.
 * Route : /campaigns/:campaignId/rule-training (?chapterId= précoche les scènes d'une aventure).
 */
@Component({
  selector: 'app-rule-training',
  imports: [FormsModule, RouterLink, TranslatePipe, LucideAngularModule],
  templateUrl: './rule-training.component.html',
  styleUrls: ['./rule-training.component.scss']
})
export class RuleTrainingComponent implements OnInit, OnDestroy {
  readonly ArrowLeft = ArrowLeft;
  readonly ArrowRight = ArrowRight;
  readonly BookOpen = BookOpen;
  readonly Check = Check;
  readonly ExternalLink = ExternalLink;
  readonly GraduationCap = GraduationCap;
  readonly RotateCcw = RotateCcw;
  readonly Sparkles = Sparkles;
  readonly maxScenes = MAX_TRAINING_SCENES;

  private readonly route = inject(ActivatedRoute);
  private readonly service = inject(RuleTrainingService);

  readonly campaignId = this.route.snapshot.paramMap.get('campaignId') ?? '';

  phase: Phase = 'loading';
  options: RuleTrainingOptions | null = null;
  progress: TrainingProgress = {};

  selectedScenes = new Set<string>();
  selectedSections = new Set<string>();
  /** Le MJ a coché ou décoché une section lui-même : on ne recoche plus à sa place. */
  private sectionsTouched = false;
  /** Le MJ a demandé à voir aussi les sections rédigées dans l'autre langue que l'interface. */
  showOtherLanguage = false;

  /** Message affiché au-dessus du choix (série vide, échec). */
  notice = '';
  noticeParams: Record<string, unknown> = {};

  series: RuleDrillSeries | null = null;
  drills: DrillState[] = [];
  index = 0;
  /** Situations posées depuis l'ouverture de la page. */
  private asked: string[] = [];
  /** Sections notées « À revoir » dans la série en cours. */
  private flagged = new Set<string>();

  private loadSub: Subscription | null = null;
  private seriesSub: Subscription | null = null;
  private reviewSub: Subscription | null = null;

  ngOnInit(): void {
    this.loadSub = this.service.options(this.campaignId).subscribe({
      next: options => this.applyOptions(options),
      error: () => { this.phase = 'loadFailed'; }
    });
  }

  ngOnDestroy(): void {
    this.loadSub?.unsubscribe();
    this.seriesSub?.unsubscribe();
    this.reviewSub?.unsubscribe();
  }

  private applyOptions(options: RuleTrainingOptions): void {
    this.options = options;
    if (options.status === 'NO_SYSTEM') { this.phase = 'noSystem'; return; }
    if (options.status === 'NO_RULES') { this.phase = 'noRules'; return; }
    this.progress = readProgress(options.gameSystemId);
    const chapterId = this.route.snapshot.queryParamMap.get('chapterId');
    const adventure = options.adventures.find(a => a.id === chapterId);
    if (adventure) {
      adventure.scenes.slice(0, MAX_TRAINING_SCENES).forEach(s => this.selectedScenes.add(s.id));
    }
    this.applySuggestedSections();
    this.phase = 'setup';
  }

  // ─────────────── Choix des scènes ───────────────

  get adventures(): RuleTrainingAdventure[] {
    return this.options?.adventures ?? [];
  }

  isSceneSelected(id: string): boolean {
    return this.selectedScenes.has(id);
  }

  /** Une scène de plus peut-elle être cochée ? */
  canSelectScene(id: string): boolean {
    return this.selectedScenes.has(id) || this.selectedScenes.size < MAX_TRAINING_SCENES;
  }

  toggleScene(id: string): void {
    if (this.selectedScenes.has(id)) this.selectedScenes.delete(id);
    else if (this.selectedScenes.size < MAX_TRAINING_SCENES) this.selectedScenes.add(id);
    this.onScenesChanged();
  }

  isAdventureSelected(adventure: RuleTrainingAdventure): boolean {
    return adventure.scenes.every(s => this.selectedScenes.has(s.id));
  }

  /** Coche toutes les scènes de l'aventure (dans la limite), ou les décoche si elles le sont toutes. */
  toggleAdventure(adventure: RuleTrainingAdventure): void {
    if (this.isAdventureSelected(adventure)) {
      adventure.scenes.forEach(s => this.selectedScenes.delete(s.id));
    } else {
      for (const scene of adventure.scenes) {
        if (this.selectedScenes.size >= MAX_TRAINING_SCENES) break;
        this.selectedScenes.add(scene.id);
      }
    }
    this.onScenesChanged();
  }

  private onScenesChanged(): void {
    if (!this.sectionsTouched) this.applySuggestedSections();
  }

  // ─────────────── Choix des sections ───────────────

  get sections(): RuleTrainingSection[] {
    return this.options?.sections ?? [];
  }

  /** Sections rédigées dans la langue de l'interface : les seules cochées d'office. */
  private get sectionsInLanguage(): RuleTrainingSection[] {
    return this.sections.filter(s => !s.otherLanguage);
  }

  /** Sections listées : celles de l'autre langue n'apparaissent que sur demande. */
  get visibleSections(): RuleTrainingSection[] {
    return this.showOtherLanguage ? this.sections : this.sectionsInLanguage;
  }

  get otherLanguageCount(): number {
    return this.sections.length - this.sectionsInLanguage.length;
  }

  /** Phrase qui annonce ces sections : elle ne dit « pas proposées » que tant qu'elles sont masquées. */
  get otherLanguageNoteKey(): string {
    const shown = this.showOtherLanguage ? 'Shown' : '';
    return `ruleTraining.otherLanguage${shown}${this.otherLanguageCount === 1 ? 'One' : 'Many'}`;
  }

  /** Affiche ou masque les sections de l'autre langue ; masquées, elles sont aussi décochées. */
  toggleOtherLanguage(): void {
    this.showOtherLanguage = !this.showOtherLanguage;
    if (!this.showOtherLanguage) {
      this.sections.filter(s => s.otherLanguage).forEach(s => this.selectedSections.delete(s.title));
    }
  }

  private applySuggestedSections(): void {
    const types = this.adventures
      .flatMap(a => a.scenes)
      .filter(s => this.selectedScenes.has(s.id))
      .map(s => s.type);
    this.selectedSections = new Set(suggestedTitles(this.sectionsInLanguage, types));
  }

  isSectionSelected(title: string): boolean {
    return this.selectedSections.has(title);
  }

  toggleSection(title: string): void {
    if (this.selectedSections.has(title)) this.selectedSections.delete(title);
    else this.selectedSections.add(title);
    this.sectionsTouched = true;
  }

  /** Revient aux sections conseillées pour les scènes cochées. */
  resetSections(): void {
    this.sectionsTouched = false;
    this.applySuggestedSections();
  }

  get sectionsWereTouched(): boolean {
    return this.sectionsTouched;
  }

  stateOf(title: string): SectionState {
    return sectionState(this.progress, title);
  }

  seenCount(title: string): number {
    return this.progress[title]?.seen ?? 0;
  }

  get overBudget(): boolean {
    return exceedsBudget(this.sections, this.selectedSections);
  }

  // ─────────────── Série ───────────────

  get canStart(): boolean {
    return this.selectedSections.size > 0;
  }

  start(): void {
    if (!this.canStart || this.phase === 'preparing') return;
    this.notice = '';
    this.phase = 'preparing';
    const inBookOrder = this.sections.map(s => s.title).filter(t => this.selectedSections.has(t));
    const sceneIds = this.adventures.flatMap(a => a.scenes).map(s => s.id).filter(id => this.selectedScenes.has(id));
    this.seriesSub?.unsubscribe();
    this.seriesSub = this.service.series(this.campaignId, {
      sceneIds,
      sectionTitles: orderByPriority(inBookOrder, this.progress),
      avoid: this.asked.slice(-MAX_AVOIDED)
    }).subscribe({
      next: series => this.applySeries(series),
      error: err => {
        const reason: unknown = err?.error?.error;
        this.showNotice(typeof reason === 'string' && reason ? 'ruleTraining.failedReason' : 'ruleTraining.failed',
          { reason });
      }
    });
  }

  private applySeries(series: RuleDrillSeries): void {
    if (series.drills.length === 0) {
      this.showNotice(series.dropped > 0 ? 'ruleTraining.allDropped' : 'ruleTraining.nothingFound');
      return;
    }
    this.series = series;
    this.drills = series.drills.map(drill => ({
      drill, answer: '', revealed: false, outcome: null, comparing: false, compareFailed: false, compareError: '', review: null
    }));
    this.asked.push(...series.drills.map(d => d.situation));
    this.flagged.clear();
    this.index = 0;
    this.phase = 'drill';
  }

  private showNotice(key: string, params: Record<string, unknown> = {}): void {
    this.notice = key;
    this.noticeParams = params;
    this.phase = 'setup';
  }

  get current(): DrillState | null {
    return this.drills[this.index] ?? null;
  }

  get isLast(): boolean {
    return this.index >= this.drills.length - 1;
  }

  reveal(): void {
    if (this.current) this.current.revealed = true;
  }

  /** Demande à l'IA de comparer la décision écrite au passage des règles. */
  compare(): void {
    const state = this.current;
    if (!state?.answer.trim() || state.comparing) return;
    state.comparing = true;
    state.compareFailed = false;
    state.compareError = '';
    this.reviewSub?.unsubscribe();
    this.reviewSub = this.service.review(this.campaignId, {
      section: state.drill.section,
      situation: state.drill.situation,
      excerpt: state.drill.excerpt,
      ruling: state.drill.ruling,
      answer: state.answer.trim()
    }).subscribe({
      next: review => {
        state.review = review;
        state.comparing = false;
      },
      error: err => {
        const reason: unknown = err?.error?.error;
        state.compareFailed = true;
        state.compareError = typeof reason === 'string' ? reason : '';
        state.comparing = false;
      }
    });
  }

  /** Le MJ se note, la section s'en souvient, et la série avance. */
  rate(outcome: DrillOutcome): void {
    const state = this.current;
    if (!state || state.outcome) return;
    state.outcome = outcome;
    if (outcome === 'review') this.flagged.add(state.drill.section);
    this.progress = recordOutcome(this.progress, state.drill.section, outcome, this.flagged.has(state.drill.section));
    writeProgress(this.options?.gameSystemId, this.progress);
    this.reviewSub?.unsubscribe();
    state.comparing = false;
    if (this.isLast) this.phase = 'summary';
    else this.index++;
  }

  /** Abandonne la série en cours (les situations déjà notées le restent). */
  stop(): void {
    this.reviewSub?.unsubscribe();
    this.backToSetup();
  }

  backToSetup(): void {
    this.series = null;
    this.drills = [];
    this.index = 0;
    this.notice = '';
    if (!this.sectionsTouched) this.applySuggestedSections();
    this.phase = 'setup';
  }

  // ─────────────── Bilan ───────────────

  get knownCount(): number {
    return this.drills.filter(d => d.outcome === 'known').length;
  }

  /** Sections d'une situation notée « À revoir », sans doublon, dans l'ordre de la série. */
  get sectionsToReview(): string[] {
    return [...new Set(this.drills.filter(d => d.outcome === 'review').map(d => d.drill.section))];
  }

  /** Nouvel onglet : on ne quitte pas l'entraînement pour relire une règle. */
  openRules(): void {
    window.open(this.rulesUrl, '_blank', 'noopener');
  }

  get rulesUrl(): string {
    return `/game-systems/${this.options?.gameSystemId}/edit`;
  }

  get chooseSystemUrl(): string {
    return `/campaigns/${this.campaignId}`;
  }
}
