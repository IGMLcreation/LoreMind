import { Component, OnDestroy, OnInit, ViewChild } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { Subscription, map, of, switchMap } from 'rxjs';

import { ActivatedRoute, Router } from '@angular/router';
import { FormsModule } from '@angular/forms';
import {
  LucideAngularModule, LucideIconData, Save, ArrowLeft, Dices, Plus, Trash2, ChevronDown, ChevronRight, Upload,
  Sparkles, Info, BookOpen, LayoutTemplate, Search, WandSparkles
} from 'lucide-angular';
import { Check, Pencil } from 'lucide-angular';
import { MarkdownPipe } from '../../shared/markdown.pipe';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { GameSystemService } from '../../services/game-system.service';
import { SheetFieldProposal, SheetKind } from '../../services/game-system.model';
import { FieldType, TemplateField } from '../../services/template.model';
import { addProposedFields, isAlreadyInSheet, rulesForProposal } from '../sheet-proposal.util';
import { importTranslation } from '../rules-import.util';
import { TemplateFieldsEditorComponent } from '../../shared/template-fields-editor/template-fields-editor.component';
import { SpellCatalogEditorComponent, SpellView } from '../spell-catalog-editor/spell-catalog-editor.component';
import { SpellDraft, firstUnnamedSpell, hasInvalidField, toDraft, toPayload } from '../spell-catalog.util';

/**
 * Éditeur plein écran d'un GameSystem. Rôle double création/édition :
 *  - `/game-systems/create` → POST au submit
 *  - `/game-systems/:id/edit` → PUT au submit
 *
 * Quatre onglets (Présentation / Règles / Structure des fiches / Sorts) sur UN seul formulaire : changer
 * d'onglet ne perd rien, et l'enregistrement porte sur tout. L'onglet affiché est
 * rappelé dans l'URL (`?tab=rules`, `&sheet=enemy`) pour survivre à un rechargement.
 *
 * Règles par sections : au lieu d'un gros textarea de markdown, on présente
 * une liste de cartes repliables (une par section H2). Au load on parse
 * le markdown existant, au submit on le reconstruit. Les noms suggérés
 * (Combat, Classes…) guident sans imposer — c'est le même mapping que
 * le backend utilise pour filtrer les sections à injecter dans l'IA.
 */
interface RuleSection {
  title: string;
  content: string;
  collapsed: boolean;
  /**
   * Vrai : le texte brut (markdown) est ouvert dans une zone de saisie. Faux : la section se
   * lit mise en forme. Une section qui a du texte s'ouvre en lecture, une section vide en saisie.
   */
  editing: boolean;
}

/**
 * Sections suggérées : mécaniques de jeu uniquement. Lore/factions/PNJ
 * appartiennent au module Lore de LoreMind (décrit l'univers de l'utilisateur),
 * pas au GameSystem (décrit les règles). Séparation volontaire.
 */
const SUGGESTED_SECTIONS = [
  'Combat', 'Classes', 'Stats', 'Magie', 'Monstres', 'Progression'
];

/** Suggestions de champs pour la fiche PJ — generiques (extension par template). */
const CHARACTER_FIELD_SUGGESTIONS = ['Histoire', 'Personnalite', 'Apparence', 'Notes'];

/** Suggestions de champs pour la fiche PNJ — focus sur les besoins MJ. */
const NPC_FIELD_SUGGESTIONS = ['Motivation', 'Apparence', 'Faction', 'Notes MJ'];

/** Suggestions de champs pour la fiche ENNEMI — stats de combat. */
const ENEMY_FIELD_SUGGESTIONS = ['Stats', 'Attaques', 'Capacités', 'Faiblesses', 'Butin', 'Tactique'];

/** Langue d'une version des règles. */
type RulesLang = 'fr' | 'en';

/** Onglets de l'écran. */
type EditTab = 'general' | 'rules' | 'sheets' | 'spells';
const TABS: EditTab[] = ['general', 'rules', 'sheets', 'spells'];
const SHEET_KINDS: SheetKind[] = ['character', 'npc', 'enemy'];

/** Au-delà, les sections s'ouvrent repliées : un livre importé en compte vite cinquante. */
const COLLAPSE_ABOVE = 5;
/** Note d'import selon la façon dont le livre a été découpé (rien à dire quand c'est l'IA). */
const SPLIT_NOTES: Record<string, string> = {
  bookmarks: 'gameSystemEdit.importSplitBookmarks',
  headings: 'gameSystemEdit.importSplitHeadings'
};

/**
 * Proposition de champs pour une fiche, tirée des règles par l'IA. `fields` vaut null
 * tant qu'aucune proposition n'est affichée, et [] si les règles ne décrivent pas la fiche.
 */
interface SheetProposalState {
  loading: boolean;
  error: string | null;
  fields: SheetFieldProposal[] | null;
  /** Noms (en minuscules) des champs cochés. */
  selected: Set<string>;
  /** Nombre de champs ajoutés au dernier clic (message de confirmation). */
  added: number | null;
}

const emptyProposal = (): SheetProposalState =>
  ({ loading: false, error: null, fields: null, selected: new Set<string>(), added: null });

@Component({
    selector: 'app-game-system-edit',
    imports: [FormsModule, NgTemplateOutlet, LucideAngularModule, TranslatePipe, MarkdownPipe, TemplateFieldsEditorComponent,
      SpellCatalogEditorComponent],
    templateUrl: './game-system-edit.component.html',
    styleUrls: ['./game-system-edit.component.scss']
})
export class GameSystemEditComponent implements OnInit, OnDestroy {
  readonly Save = Save;
  readonly ArrowLeft = ArrowLeft;
  readonly Dices = Dices;
  readonly Plus = Plus;
  readonly Trash2 = Trash2;
  readonly Pencil = Pencil;
  readonly Check = Check;
  readonly ChevronDown = ChevronDown;
  readonly ChevronRight = ChevronRight;
  readonly Upload = Upload;
  readonly Sparkles = Sparkles;
  readonly Search = Search;

  id: string | null = null;

  readonly tabs = TABS;
  tab: EditTab = 'general';
  readonly sheetKinds = SHEET_KINDS;
  /** Fiche dont la structure est affichée (onglet Structure des fiches). */
  sheetKind: SheetKind = 'character';
  /** Recherche dans les sections de règles (titre ou texte). */
  sectionFilter = '';
  /** Enregistrement en cours. */
  saving = false;
  /** Clé de traduction du dernier refus d'enregistrement. */
  saveError: string | null = null;

  /** Import PDF en cours (appel LLM long) → désactive le bouton + spinner. */
  importing = false;
  /** Message de succès post-import (sections ajoutées, pages, OCR). */
  importNote: string | null = null;
  /** Message d'erreur d'import (Brain injoignable, PDF illisible…). */
  importError: string | null = null;
  /** Libellé de l'étape courante (« Extraction… », « Analyse… (3/12) »). */
  importPhase = '';
  /** Avancement de la structuration ; null pendant l'extraction (total inconnu). */
  importProgress: { current: number; total: number } | null = null;
  /** Titres de sections trouvés au fil de l'eau (affichage live). */
  importFound: string[] = [];
  /**
   * Dernier message de statut du flux (fournisseur saturé → retry, morceau
   * re-découpé/ignoré…). Effacé à chaque progression : il explique l'ATTENTE
   * en cours, pas l'historique.
   */
  importStatus: string | null = null;
  /**
   * Secondes écoulées depuis le dernier évènement du flux. Un morceau peut occuper
   * l'IA plusieurs minutes (et un nouvel essai après une erreur autant) : sans ce
   * compteur, l'écran paraît figé alors que l'import avance.
   */
  importWaitSeconds = 0;
  private lastImportEventAt = 0;
  private importWaitTimer?: ReturnType<typeof setInterval>;

  name = '';
  description = '';
  author = '';
  /** Règles en deux langues : sections par langue ; l'onglet affiché est `rulesLang`. */
  sectionsByLang: Record<RulesLang, RuleSection[]> = { fr: [], en: [] };
  rulesLang: RulesLang = 'fr';
  readonly rulesLangs: RulesLang[] = ['fr', 'en'];

  /** Sections de l'onglet affiché (même tableau : push/splice modifient la bonne langue). */
  get sections(): RuleSection[] {
    return this.sectionsByLang[this.rulesLang];
  }
  characterTemplate: TemplateField[] = [];
  npcTemplate: TemplateField[] = [];
  enemyTemplate: TemplateField[] = [];

  /** Catalogue de sorts : les sorts eux-mêmes, et les champs propres au système que porte chacun. */
  spells: SpellDraft[] = [];
  spellTemplate: TemplateField[] = [];
  spellView: SpellView = 'catalog';
  /**
   * Le catalogue est-il celui du serveur ? Tant qu'il n'a pas été lu (ou si sa lecture a
   * échoué), l'enregistrement ne l'envoie pas : un catalogue vide effacerait les sorts.
   */
  spellsLoaded = false;
  spellsLoadFailed = false;
  @ViewChild(SpellCatalogEditorComponent) private spellEditor?: SpellCatalogEditorComponent;

  /** Type d'acteur Foundry (posé par l'import de structure). */
  foundryActorType: string | null = null;
  /** Import de structure Foundry en cours. */
  importingStructure = false;
  importStructureError: string | null = null;

  readonly suggestedSections = SUGGESTED_SECTIONS;
  readonly characterFieldSuggestions = CHARACTER_FIELD_SUGGESTIONS;
  readonly npcFieldSuggestions = NPC_FIELD_SUGGESTIONS;
  readonly enemyFieldSuggestions = ENEMY_FIELD_SUGGESTIONS;

  /** Propositions de champs par fiche (PJ, PNJ, ennemi), indépendantes les unes des autres. */
  proposals: Record<SheetKind, SheetProposalState> = {
    character: emptyProposal(), npc: emptyProposal(), enemy: emptyProposal()
  };
  private proposalSubs: Partial<Record<SheetKind, Subscription>> = {};

  constructor(
    private route: ActivatedRoute,
    private router: Router,
    private service: GameSystemService,
    private translate: TranslateService
  ) {}

  ngOnInit(): void {
    // Onglet de règles par défaut : la langue de l'interface.
    this.rulesLang = this.translate.getCurrentLang() === 'en' ? 'en' : 'fr';
    this.id = this.route.snapshot.paramMap.get('id');
    // Création : on commence par le nom. Édition : on vient le plus souvent pour les règles.
    const query = this.route.snapshot.queryParamMap;
    this.tab = TABS.find(t => t === query.get('tab')) ?? (this.id ? 'rules' : 'general');
    this.sheetKind = SHEET_KINDS.find(k => k === query.get('sheet')) ?? 'character';
    if (this.id) {
      this.service.getById(this.id).subscribe({
        next: (gs) => {
          this.name = gs.name;
          this.description = gs.description ?? '';
          this.author = gs.author ?? '';
          this.sectionsByLang = {
            fr: this.collapseIfMany(this.parseMarkdown(gs.rulesMarkdown ?? '')),
            en: this.collapseIfMany(this.parseMarkdown(gs.rulesMarkdownEn ?? ''))
          };
          this.characterTemplate = gs.characterTemplate ? [...gs.characterTemplate] : [];
          this.npcTemplate = gs.npcTemplate ? [...gs.npcTemplate] : [];
          this.enemyTemplate = gs.enemyTemplate ? [...gs.enemyTemplate] : [];
          this.foundryActorType = gs.foundryActorType ?? null;
        },
        error: () => this.back()
      });
      this.service.getSpells(this.id).subscribe({
        next: catalog => {
          this.spellTemplate = catalog.template ?? [];
          this.spells = (catalog.spells ?? []).map(toDraft);
          this.spellsLoaded = true;
        },
        error: () => { this.spellsLoadFailed = true; }
      });
    } else {
      // Nouveau système : son catalogue est celui qu'on saisit ici.
      this.spellsLoaded = true;
    }
  }

  // --- Onglets --------------------------------------------------------------

  selectTab(tab: EditTab): void {
    this.tab = tab;
    this.rememberTab();
  }

  selectSheet(kind: SheetKind): void {
    this.sheetKind = kind;
    this.rememberTab();
  }

  /** Garde l'onglet dans l'URL, sans ajouter d'entrée à l'historique. */
  private rememberTab(): void {
    this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { tab: this.tab, sheet: this.tab === 'sheets' ? this.sheetKind : null },
      queryParamsHandling: 'merge',
      replaceUrl: true
    });
  }

  tabIcon(tab: EditTab): LucideIconData {
    if (tab === 'general') return Info;
    if (tab === 'spells') return WandSparkles;
    return tab === 'rules' ? BookOpen : LayoutTemplate;
  }

  // --- Sections de règles : recherche et repli -------------------------------

  /** Sections affichées : toutes, ou celles dont le titre ou le texte contient la recherche. */
  get visibleSections(): RuleSection[] {
    const needle = this.sectionFilter.trim().toLowerCase();
    if (!needle) return this.sections;
    return this.sections.filter(s =>
      s.title.toLowerCase().includes(needle) || s.content.toLowerCase().includes(needle));
  }

  get allCollapsed(): boolean {
    return this.visibleSections.length > 0 && this.visibleSections.every(s => s.collapsed);
  }

  /** Replie tout, ou déplie tout si tout l'est déjà (sections affichées seulement). */
  toggleAllCollapsed(): void {
    const collapsed = !this.allCollapsed;
    this.visibleSections.forEach(s => { s.collapsed = collapsed; });
  }

  private collapseIfMany(sections: RuleSection[]): RuleSection[] {
    if (sections.length > COLLAPSE_ABOVE) sections.forEach(s => { s.collapsed = true; });
    return sections;
  }

  /** Noms de section déjà utilisés — pour désactiver les suggestions en doublon. */
  isSectionUsed(title: string): boolean {
    const lower = title.toLowerCase();
    return this.sections.some(s => s.title.toLowerCase() === lower);
  }

  /** Ajoute une section avec un nom suggéré. */
  addSuggested(title: string): void {
    if (this.isSectionUsed(title)) return;
    this.sectionFilter = '';
    this.sections.push({ title, content: '', collapsed: false, editing: true });
  }

  /** Ajoute une section vierge (titre à remplir). */
  addBlank(): void {
    this.sectionFilter = '';
    this.sections.push({ title: '', content: '', collapsed: false, editing: true });
  }

  // --- Import d'un PDF de règles -------------------------------------------

  /** Déclenché par le <input file> caché : lance l'import du PDF choisi. */
  onPdfSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    // Reset de la valeur : re-sélectionner le même fichier doit re-déclencher.
    input.value = '';
    if (file) this.importPdf(file);
  }

  private importPdf(file: File): void {
    this.importing = true;
    this.importNote = null;
    this.importError = null;
    this.importPhase = this.translate.instant('gameSystemEdit.importExtracting');
    this.importProgress = null;
    this.importFound = [];
    this.importStatus = null;
    this.startImportWait();

    this.service.importRulesStream(file).subscribe({
      next: (ev) => {
        this.lastImportEventAt = Date.now();
        this.importWaitSeconds = 0;
        if (ev.type === 'progress') {
          // Un morceau vient d'aboutir : le message d'attente est obsolète.
          this.importStatus = null;
          if (ev.total === 0) {
            // Phase d'extraction (total encore inconnu).
            this.importPhase = this.translate.instant('gameSystemEdit.importExtracting');
            this.importProgress = null;
          } else {
            this.importPhase = this.translate.instant('gameSystemEdit.importAnalyzing', { current: ev.current, total: ev.total });
            this.importProgress = { current: ev.current, total: ev.total };
            for (const t of ev.newSectionTitles) {
              if (!this.importFound.includes(t)) this.importFound.push(t);
            }
          }
        } else if (ev.type === 'status') {
          this.importStatus = ev.message;
        } else if (ev.type === 'done') {
          this.finishImport(ev.sections, ev.pageCount, ev.ocrPageCount, ev.sectionsByLanguage, ev.sourceLanguage,
            ev.untranslatedTitles ?? [], ev.splitMethod);
        }
      },
      error: (err: Error) => {
        this.resetImportProgress();
        this.importError = err?.message
          ? this.translate.instant('gameSystemEdit.importFailedReason', { reason: err.message })
          : this.translate.instant('gameSystemEdit.importFailed');
      }
    });
  }

  private finishImport(sections: Record<string, string>, pageCount: number, ocrPageCount: number,
                       byLanguage?: Record<string, Record<string, string>>, sourceLanguage?: string | null,
                       untranslated: string[] = [], splitMethod?: string | null): void {
    this.resetImportProgress();
    // Règles en deux langues (Brain récent) : chaque version va dans son onglet ; sinon,
    // les sections vont dans l'onglet affiché (comportement historique).
    const bilingual = !!byLanguage && Object.keys(byLanguage).some(l => l === 'fr' || l === 'en');
    let added = 0;
    if (bilingual) {
      for (const lang of this.rulesLangs) {
        const merged = this.mergeImportedSections(byLanguage![lang] ?? {}, this.sectionsByLang[lang]);
        if (lang === this.rulesLang || added === 0) added = Math.max(added, merged);
      }
    } else {
      added = this.mergeImportedSections(sections, this.sections);
    }
    if (added === 0) {
      this.importError = this.translate.instant('gameSystemEdit.importNoRules');
      return;
    }
    const ocr = ocrPageCount > 0
      ? this.translate.instant('gameSystemEdit.importOcrSuffix', { count: ocrPageCount })
      : '';
    this.importNote = this.translate.instant('gameSystemEdit.importNote', {
      added,
      pages: pageCount,
      ocr
    });
    // Livre découpé par sa propre structure, sans IA : on le dit, les titres sont ceux du livre.
    const splitKey = SPLIT_NOTES[splitMethod ?? ''];
    if (splitKey) this.importNote += ' ' + this.translate.instant(splitKey);
    const translationNote = this.importTranslationNote(byLanguage, sourceLanguage, untranslated);
    if (translationNote) this.importNote += ' ' + translationNote;
    this.importNote += ' ' + this.translate.instant('gameSystemEdit.importSheetHint');
  }

  /**
   * Ce que l'import dit de la traduction : faite, faite en partie (des sections gardent leur
   * texte d'origine) ou non aboutie (seul l'onglet de la langue du livre est rempli).
   */
  private importTranslationNote(byLanguage: Record<string, Record<string, string>> | undefined,
                                sourceLanguage: string | null | undefined, untranslated: string[]): string {
    const outcome = importTranslation(byLanguage, sourceLanguage, untranslated, this.rulesLangs);
    if (outcome.kind === 'none') return '';
    const langName = (l: string) => this.translate.instant('gameSystemEdit.lang.' + l);
    const source = langName(outcome.source);
    const target = outcome.targets.map(langName).join(', ');
    if (outcome.kind === 'failed') {
      return this.translate.instant('gameSystemEdit.importNotTranslated', { source, target });
    }
    const translated = this.translate.instant('gameSystemEdit.importTranslated', { source, target });
    if (outcome.kind === 'translated') return translated;
    return translated + ' ' + this.translate.instant('gameSystemEdit.importPartlyTranslated', {
      count: outcome.count, total: outcome.total, target, titles: outcome.titles
    });
  }

  /** Nombre de sections non vides d'une langue (badge de l'onglet). */
  sectionCount(lang: RulesLang): number {
    return this.sectionsByLang[lang].filter(s => s.title.trim() || s.content.trim()).length;
  }

  private resetImportProgress(): void {
    this.importing = false;
    this.importPhase = '';
    this.importProgress = null;
    this.stopImportWait();
  }

  ngOnDestroy(): void {
    this.stopImportWait();
    Object.values(this.proposalSubs).forEach(sub => sub?.unsubscribe());
  }

  // --- Proposition de champs de fiche à partir des règles -------------------

  /**
   * Règles envoyées à l'IA (fiches et sorts) : la version affichée, sinon l'autre
   * (cf. rulesForProposal).
   */
  get proposalRules(): { title: string; content: string }[] {
    const other: RulesLang = this.rulesLang === 'fr' ? 'en' : 'fr';
    return rulesForProposal(this.sections, this.sectionsByLang[other]);
  }

  /** Sans règle, il n'y a rien à lire : le bouton de proposition est désactivé. */
  get hasRulesForProposal(): boolean {
    return this.proposalRules.length > 0;
  }

  /** Etat de la proposition d'une fiche (le gabarit partage passe `kind` sans type). */
  proposal(kind: SheetKind): SheetProposalState {
    return this.proposals[kind];
  }

  templateOf(kind: SheetKind): TemplateField[] {
    if (kind === 'character') return this.characterTemplate;
    return kind === 'npc' ? this.npcTemplate : this.enemyTemplate;
  }

  /**
   * Demande à l'IA les champs de la fiche d'après les règles affichées (enregistrées ou
   * non). Rien n'est modifié tant que l'utilisateur n'a pas choisi des champs.
   */
  proposeSheet(kind: SheetKind): void {
    const sections = this.proposalRules;
    if (this.proposals[kind].loading || !sections.length) return;
    this.proposals[kind] = { ...emptyProposal(), loading: true };
    this.proposalSubs[kind]?.unsubscribe();
    this.proposalSubs[kind] = this.service.proposeSheet({
      sheet: kind,
      systemName: this.name.trim(),
      sections,
      existingFields: this.templateOf(kind).map(f => f.name?.trim()).filter((n): n is string => !!n)
    }).subscribe({
      next: ({ fields }) => {
        const proposed = fields ?? [];
        // Cochés d'office : les champs nouveaux. Ceux déjà dans la fiche restent grisés.
        const selected = new Set(proposed
          .filter(f => !isAlreadyInSheet(this.templateOf(kind), f.name))
          .map(f => f.name.trim().toLowerCase()));
        this.proposals[kind] = { ...emptyProposal(), fields: proposed, selected };
      },
      error: (err) => {
        const reason = err?.error?.error;
        this.proposals[kind] = {
          ...emptyProposal(),
          error: reason
            ? this.translate.instant('gameSystemEdit.sheetFailedReason', { reason })
            : this.translate.instant('gameSystemEdit.sheetFailed')
        };
      }
    });
  }

  isInSheet(kind: SheetKind, name: string): boolean {
    return isAlreadyInSheet(this.templateOf(kind), name);
  }

  isProposedSelected(kind: SheetKind, name: string): boolean {
    return !this.isInSheet(kind, name) && this.proposals[kind].selected.has(name.trim().toLowerCase());
  }

  toggleProposed(kind: SheetKind, name: string): void {
    const key = name.trim().toLowerCase();
    const selected = this.proposals[kind].selected;
    if (!selected.delete(key)) selected.add(key);
  }

  /** Champs cochés qui ne sont pas encore dans la fiche. */
  selectedProposals(kind: SheetKind): SheetFieldProposal[] {
    return (this.proposals[kind].fields ?? []).filter(f => this.isProposedSelected(kind, f.name));
  }

  /**
   * Ajoute les champs cochés à la suite du modèle. Les champs existants ne sont ni
   * renommés ni retirés : les fiches déjà remplies gardent tout leur contenu.
   */
  addSelectedProposals(kind: SheetKind): void {
    const chosen = this.selectedProposals(kind);
    if (!chosen.length) return;
    const next = addProposedFields(this.templateOf(kind), chosen);
    const added = next.length - this.templateOf(kind).length;
    if (kind === 'character') this.characterTemplate = next;
    else if (kind === 'npc') this.npcTemplate = next;
    else this.enemyTemplate = next;
    this.proposals[kind].selected = new Set<string>();
    this.proposals[kind].added = added;
  }

  dismissProposal(kind: SheetKind): void {
    this.proposalSubs[kind]?.unsubscribe();
    this.proposals[kind] = emptyProposal();
  }

  /** Clé de traduction du type d'un champ proposé (libellés de l'éditeur de modèle). */
  proposedTypeKey(type: FieldType): string {
    if (type === 'NUMBER') return 'templateFieldsEditor.typeNumber';
    return type === 'KEY_VALUE_LIST' ? 'templateFieldsEditor.typeKeyValue' : 'templateFieldsEditor.typeText';
  }

  /** Le compteur ne s'affiche qu'au-delà de quelques secondes sans nouvelle. */
  get importWaitLabel(): string | null {
    const s = this.importWaitSeconds;
    if (s < 15) return null;
    const m = Math.floor(s / 60);
    return m > 0 ? `${m} min ${String(s % 60).padStart(2, '0')} s` : `${s} s`;
  }

  private startImportWait(): void {
    this.stopImportWait();
    this.lastImportEventAt = Date.now();
    this.importWaitSeconds = 0;
    this.importWaitTimer = setInterval(() => {
      this.importWaitSeconds = Math.floor((Date.now() - this.lastImportEventAt) / 1000);
    }, 1000);
  }

  private stopImportWait(): void {
    if (this.importWaitTimer) clearInterval(this.importWaitTimer);
    this.importWaitTimer = undefined;
    this.importWaitSeconds = 0;
  }

  /**
   * Fusionne les sections proposées dans l'éditeur. Section de même titre
   * (insensible à la casse) → contenu ajouté à la suite ; sinon nouvelle carte.
   * Retourne le nombre de sections effectivement intégrées.
   */
  private mergeImportedSections(sections: Record<string, string>, target: RuleSection[]): number {
    let count = 0;
    for (const [rawTitle, rawContent] of Object.entries(sections ?? {})) {
      const title = (rawTitle ?? '').trim();
      const content = (rawContent ?? '').trim();
      if (!title || !content) continue;
      const existing = target.find(
        s => s.title.trim().toLowerCase() === title.toLowerCase()
      );
      if (existing) {
        existing.content = `${existing.content.trim()}\n\n${content}`.trim();
        existing.collapsed = false;
      } else {
        target.push({ title, content, collapsed: false, editing: false });
      }
      count++;
    }
    return count;
  }

  // --- Import d'une structure d'acteur Foundry (template ennemi) ------------

  /** Déclenché par le <input file> caché : importe la structure choisie. */
  onStructureSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (file) this.importStructureFile(file);
  }

  /**
   * Importe une structure Foundry (.json du module) : REMPLACE le template ennemi
   * par les champs mappés + pose le type d'acteur. Nécessite un système déjà
   * enregistré (id). L'utilisateur élague/renomme ensuite, puis enregistre.
   */
  private importStructureFile(file: File): void {
    if (!this.id || this.importingStructure) return;
    this.importStructureError = null;
    file.text().then(txt => {
      let structure: unknown;
      try {
        structure = JSON.parse(txt);
      } catch {
        this.importStructureError = this.translate.instant('gameSystemEdit.structureInvalid');
        return;
      }
      this.importingStructure = true;
      this.service.importFoundryStructure(this.id!, structure).subscribe({
        next: (gs) => {
          this.enemyTemplate = gs.enemyTemplate ? [...gs.enemyTemplate] : [];
          this.foundryActorType = gs.foundryActorType ?? null;
          this.importingStructure = false;
        },
        error: () => {
          this.importingStructure = false;
          this.importStructureError = this.translate.instant('gameSystemEdit.structureFailed');
        }
      });
    });
  }

  removeSection(section: RuleSection): void {
    const index = this.sections.indexOf(section);
    if (index >= 0) this.sections.splice(index, 1);
  }

  toggleCollapse(section: RuleSection): void {
    section.collapsed = !section.collapsed;
  }

  /**
   * Passe une section de la lecture à la saisie, ou l'inverse. En ouvrant la saisie, le
   * curseur va dans la zone de texte de la carte.
   */
  toggleEdit(section: RuleSection, card?: HTMLElement): void {
    section.editing = !section.editing;
    section.collapsed = false;
    if (section.editing && card) {
      setTimeout(() => card.querySelector<HTMLTextAreaElement>('textarea.section-content')?.focus());
    }
  }

  submit(): void {
    if (!this.name.trim() || this.saving) return;
    this.saveError = null;
    // Un champ sans nom ou en double bloque l'enregistrement : on montre la fiche en cause.
    const invalid = SHEET_KINDS.find(kind => this.hasInvalidList(this.templateOf(kind)));
    if (invalid) {
      this.saveError = 'gameSystemEdit.invalidFields';
      this.tab = 'sheets';
      this.selectSheet(invalid);
      return;
    }
    if (this.spellsLoaded && hasInvalidField(this.spellTemplate)) {
      this.saveError = 'spellCatalog.invalidFields';
      this.spellView = 'fields';
      this.selectTab('spells');
      return;
    }
    const unnamed = this.spellsLoaded ? firstUnnamedSpell(this.spells) : null;
    if (unnamed) {
      this.saveError = 'spellCatalog.unnamedSpell';
      this.selectTab('spells');
      // L'onglet vient peut-être d'être affiché : on attend que son contenu existe.
      setTimeout(() => this.spellEditor?.reveal(unnamed));
      return;
    }
    const payload = {
      name: this.name.trim(),
      description: this.description.trim() || null,
      author: this.author.trim() || null,
      rulesMarkdown: this.serializeMarkdown(this.sectionsByLang.fr),
      rulesMarkdownEn: this.serializeMarkdown(this.sectionsByLang.en),
      characterTemplate: this.characterTemplate,
      npcTemplate: this.npcTemplate,
      enemyTemplate: this.enemyTemplate,
      foundryActorType: this.foundryActorType,
      isPublic: false
    };
    const req = this.id
      ? this.service.update(this.id, payload)
      : this.service.create(payload);
    this.saving = true;
    let systemSaved = false;
    req.pipe(
      switchMap(saved => {
        systemSaved = true;
        // Un système tout juste créé a maintenant un identifiant : un nouvel essai le
        // mettra à jour au lieu d'en créer un second.
        if (saved.id) this.id = saved.id;
        if (!this.spellsLoaded || !saved.id) return of(saved);
        return this.service.saveSpells(saved.id, { template: this.spellTemplate, spells: toPayload(this.spells) })
          .pipe(map(() => saved));
      })
    ).subscribe({
      next: () => this.back(),
      error: () => {
        this.saving = false;
        this.saveError = systemSaved ? 'spellCatalog.saveFailed' : 'gameSystemEdit.saveFailed';
      }
    });
  }

  back(): void {
    this.router.navigate(['/game-systems']);
  }

  /** Validation cote front : nom vide ou doublons (case-insensitive). */
  private hasInvalidList(fields: TemplateField[]): boolean {
    const seen = new Set<string>();
    for (const f of fields) {
      const name = f.name?.trim().toLowerCase();
      if (!name) return true;
      if (seen.has(name)) return true;
      seen.add(name);
    }
    return false;
  }

  // --- Parse / Serialize markdown ------------------------------------------

  /**
   * Découpe un markdown par titres H2 en sections. Doit rester cohérent avec
   * le parser Java côté backend (regex `^##\s+…$`). Le texte avant le premier
   * H2 est volontairement perdu — le backend l'ignore aussi pour l'injection IA.
   */
  private parseMarkdown(markdown: string): RuleSection[] {
    if (!markdown) return [];
    const sections: RuleSection[] = [];
    const lines = markdown.split('\n');
    let current: RuleSection | null = null;
    const buffer: string[] = [];

    const flush = () => {
      if (current) {
        current.content = buffer.join('\n').trim();
        current.editing = !current.content;
        sections.push(current);
      }
      buffer.length = 0;
    };

    for (const line of lines) {
      // `\S` force un début de titre non-blanc : frontière déterministe entre
      // `\s+` et la capture (l'ancien `.+?`+`\s*$` backtrackait). Le trim()
      // en aval retire les espaces de fin.
      const match = line.match(/^##\s+(\S.*)$/);
      if (match) {
        flush();
        current = { title: match[1].trim(), content: '', collapsed: false, editing: false };
      } else if (current) {
        buffer.push(line);
      }
    }
    flush();
    return sections;
  }

  /** Reconstruit le markdown à partir des sections (ignore les sections vides). */
  private serializeMarkdown(sections: RuleSection[]): string | null {
    const valid = sections.filter(s => s.title.trim() || s.content.trim());
    if (valid.length === 0) return null;
    return valid
      .map(s => {
        // Le "## " est RESERVE aux titres de section (parseMarkdown decoupe dessus,
        // tout comme le parser Java cote backend). Or le contenu genere par l'IA
        // contient souvent des sous-titres "## " : sans rien faire, ils seraient
        // re-interpretes comme de nouvelles sections au rechargement -> explosion
        // de sections + sections vides. On les retrograde donc en "### " (un niveau
        // plus bas) pour garder un round-trip stable. (### / #### ne collisionnent pas.)
        const content = s.content.trim().replace(/^##[ \t]+/gm, '### ');
        return `## ${s.title.trim() || 'Sans titre'}\n${content}`;
      })
      .join('\n\n');
  }
}
