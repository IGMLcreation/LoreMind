import { Component, EventEmitter, Input, OnChanges, OnDestroy, Output, SimpleChanges } from '@angular/core';

import { TranslatePipe } from '@ngx-translate/core';
import { LucideAngularModule, User, Drama, Swords, Dices, ExternalLink, Sparkles, Table2, Package, ChevronDown, ChevronRight, Timer, Pin, BookOpen, WandSparkles } from 'lucide-angular';
import { Subscription, catchError, of } from 'rxjs';
import { CampaignService } from '../../services/campaign.service';
import { CharacterService } from '../../services/character.service';
import { NpcService } from '../../services/npc.service';
import { EnemyService } from '../../services/enemy.service';
import { Character } from '../../services/character.model';
import { Npc } from '../../services/npc.model';
import { Arc, Chapter, Scene } from '../../services/campaign.model';
import { loadCampaignTreeData, CampaignTreeData } from '../../campaigns/campaign-tree.helper';
import { byOrder, groupByFolder, FolderGroup } from '../../shared/folder-grouping.util';
import {
  SessionDicePanelComponent, DiceRollResult
} from '../session-dice-panel/session-dice-panel.component';
import { SessionAiChatPanelComponent } from '../session-ai-chat-panel/session-ai-chat-panel.component';
import { SessionRandomTablesPanelComponent } from '../session-random-tables-panel/session-random-tables-panel.component';
import { SessionItemCatalogsPanelComponent } from '../session-item-catalogs-panel/session-item-catalogs-panel.component';
import { ClocksManagerComponent } from '../../shared/clocks-manager/clocks-manager.component';
import { PlaythroughFlagsManagerComponent } from '../../shared/playthrough-flags-manager/playthrough-flags-manager.component';
import { SessionRulesPanelComponent } from '../session-rules-panel/session-rules-panel.component';

import { CampaignSpells, CampaignSpellsService } from '../../services/campaign-spells.service';
import { SessionSpellsPanelComponent } from '../session-spells-panel/session-spells-panel.component';

type TabId = 'play' | 'rules' | 'spells' | 'dice' | 'tables' | 'objects' | 'characters' | 'scenes' | 'ai';

/**
 * Panneau latéral du mode jeu : référence rapide en lecture seule.
 *
 * <p>Charge à la volée les PJ/PNJ et l'arbre de scènes de la campagne associée
 * à la session. La navigation vers les fiches s'ouvre dans un nouvel onglet
 * pour ne pas casser le flux de la session en cours.</p>
 *
 * <p>Le sous-composant {@link SessionDicePanelComponent} émet un événement
 * de jet qui remonte ici puis vers le parent via {@link rolled}.</p>
 */
@Component({
    selector: 'app-session-reference-panel',
    imports: [LucideAngularModule, TranslatePipe, SessionDicePanelComponent, SessionAiChatPanelComponent, SessionRandomTablesPanelComponent, SessionItemCatalogsPanelComponent, ClocksManagerComponent, PlaythroughFlagsManagerComponent, SessionRulesPanelComponent, SessionSpellsPanelComponent],
    templateUrl: './session-reference-panel.component.html',
    styleUrls: ['./session-reference-panel.component.scss']
})
export class SessionReferencePanelComponent implements OnChanges, OnDestroy {
  readonly User = User;
  readonly Drama = Drama;
  readonly Swords = Swords;
  readonly Dices = Dices;
  readonly ExternalLink = ExternalLink;
  readonly Sparkles = Sparkles;
  readonly Table2 = Table2;
  readonly WandSparkles = WandSparkles;
  readonly Package = Package;
  readonly ChevronDown = ChevronDown;
  readonly ChevronRight = ChevronRight;
  readonly Timer = Timer;
  readonly Pin = Pin;
  readonly BookOpen = BookOpen;

  @Input() campaignId!: string;
  /** Partie active — nécessaire pour charger les PJ (refonte Playthrough). */
  @Input() playthroughId: string | null = null;
  @Input() sessionId!: string;
  @Input() canAddToJournal = true;
  @Output() rolled = new EventEmitter<DiceRollResult>();
  /** Émis quand l'IA répond et que le MJ veut sauvegarder la réponse comme entrée. */
  @Output() aiReplyToJournal = new EventEmitter<string>();
  /** Émis pour consigner un objet de catalogue au journal (entrée NOTE). */
  @Output() noteToJournal = new EventEmitter<string>();
  /** Émis quand le MJ épingle une scène comme « scène courante » (mode cockpit). */
  @Output() pinScene = new EventEmitter<string>();

  // « Partie » par défaut : l'état de jeu (horloges + faits) est le réflexe à la table.
  activeTab: TabId = 'play';
  /** Question préremplie dans l'onglet IA (depuis l'onglet Règles) ; consommée à l'ouverture. */
  aiPrefill: string | null = null;

  characters: Character[] = [];
  npcs: Npc[] = [];
  treeData: CampaignTreeData | null = null;
  /** Catalogue de sorts du système de la campagne : il décide si l'onglet Sorts existe. */
  spellCatalog: CampaignSpells | null = null;
  private spellsSub: Subscription | null = null;

  /** Sections PJ / PNJ repliables (onglet Personnages). */
  pjCollapsed = false;
  pnjCollapsed = false;
  /** Dossiers de PNJ repliés (onglet Personnages) — par nom ('' = « Sans dossier »). */
  collapsedNpcFolders = new Set<string>();
  /** Arcs repliés dans l'onglet Scènes — repliés par défaut pour une vue d'ensemble. */
  collapsedArcs = new Set<string>();

  loadingChars = false;
  loadingTree = false;
  /** True dès qu'un tab "lourd" a été chargé pour éviter de rappeler l'API en boucle. */
  private charsLoaded = false;
  private treeLoaded = false;

  constructor(
    private campaignService: CampaignService,
    private characterService: CharacterService,
    private npcService: NpcService,
    private enemyService: EnemyService,
    private campaignSpells: CampaignSpellsService
  ) {}

  ngOnDestroy(): void {
    this.spellsSub?.unsubscribe();
  }

  get hasSpells(): boolean {
    return (this.spellCatalog?.spells.length ?? 0) > 0;
  }

  private loadSpells(): void {
    this.spellsSub?.unsubscribe();
    this.spellCatalog = null;
    if (this.activeTab === 'spells') this.activeTab = 'play';
    if (!this.campaignId) return;
    this.spellsSub = this.campaignSpells.catalogue(this.campaignId).subscribe(catalog => { this.spellCatalog = catalog; });
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['campaignId']) {
      this.charsLoaded = false;
      this.treeLoaded = false;
      this.characters = [];
      this.npcs = [];
      this.treeData = null;
      this.loadSpells();
    }
  }

  selectTab(tab: TabId): void {
    this.activeTab = tab;
    this.aiPrefill = null;
    if (tab === 'characters') this.ensureCharactersLoaded();
    if (tab === 'scenes')     this.ensureTreeLoaded();
  }

  private ensureCharactersLoaded(): void {
    if (this.charsLoaded || this.loadingChars || !this.campaignId) return;
    this.loadingChars = true;
    // PJ : propres à la Partie. PNJ : campagne-scope.
    const chars$ = this.playthroughId
        ? this.characterService.getByPlaythrough(this.playthroughId)
        : of([] as Character[]);
    chars$.pipe(catchError(() => of([] as Character[])))
      .subscribe(list => { this.characters = list; this.tryFinishCharsLoad(); });
    this.npcService.getByCampaign(this.campaignId).pipe(catchError(() => of([] as Npc[])))
      .subscribe(list => { this.npcs = list; this.tryFinishCharsLoad(); });
  }

  private tryFinishCharsLoad(): void {
    // On considère que le chargement est fini quand au moins une des deux listes
    // a été assignée (vide ou pleine). Le double subscribe ci-dessus garantit
    // qu'on tombe ici deux fois ; idempotent.
    this.loadingChars = false;
    this.charsLoaded = true;
  }

  private ensureTreeLoaded(): void {
    if (this.treeLoaded || this.loadingTree || !this.campaignId) return;
    this.loadingTree = true;
    loadCampaignTreeData(this.campaignService, this.campaignId, this.npcService, undefined, this.enemyService).pipe(
      catchError(() => of({ arcs: [], chaptersByArc: {}, scenesByChapter: {}, npcs: [], randomTables: [], enemies: [] } as CampaignTreeData))
    ).subscribe(data => {
      this.treeData = data;
      // Arcs repliés par défaut : on présente une vue d'ensemble compacte, le MJ
      // déplie l'arc qui l'intéresse.
      this.collapsedArcs = new Set(data.arcs.map(a => a.id!).filter(Boolean) as string[]);
      this.loadingTree = false;
      this.treeLoaded = true;
    });
  }

  /** Arcs triés par ordre manuel (cohérent avec l'arbre et les cartes). */
  get sortedArcs(): Arc[] {
    return [...(this.treeData?.arcs ?? [])].sort(byOrder);
  }

  toggleArc(id: string): void {
    if (this.collapsedArcs.has(id)) this.collapsedArcs.delete(id);
    else this.collapsedArcs.add(id);
  }

  isArcCollapsed(id: string): boolean {
    return this.collapsedArcs.has(id);
  }

  /** PNJ groupés par dossier (même classement que les vues cartes/sidebar). */
  get npcGroups(): FolderGroup<Npc>[] {
    return groupByFolder(this.npcs);
  }

  toggleNpcFolder(folder: string): void {
    if (this.collapsedNpcFolders.has(folder)) this.collapsedNpcFolders.delete(folder);
    else this.collapsedNpcFolders.add(folder);
  }

  isNpcFolderCollapsed(folder: string): boolean {
    return this.collapsedNpcFolders.has(folder);
  }

  /**
   * Ouvre une fiche dans un nouvel onglet pour préserver l'écran de session.
   * Le MJ peut consulter sans perdre son journal ni son historique de dés.
   */
  openInNewTab(path: (string | number)[]): void {
    const url = path.map(p => String(p)).join('/');
    window.open('/' + url, '_blank', 'noopener');
  }

  /** Chapitres/scènes triés par ordre manuel (l'arbre brut n'est pas ordonné). */
  chaptersOf(arc: Arc): Chapter[] {
    return [...(this.treeData?.chaptersByArc[arc.id!] ?? [])].sort(byOrder);
  }
  scenesOf(chapter: Chapter): Scene[] {
    return [...(this.treeData?.scenesByChapter[chapter.id!] ?? [])].sort(byOrder);
  }

  /** Onglet Règles → « Demander à l'IA » : bascule sur l'IA, question préremplie. */
  onAskAiFromRules(question: string): void {
    this.activeTab = 'ai';
    this.aiPrefill = question || null;
  }

  onDiceRolled(result: DiceRollResult): void {
    this.rolled.emit(result);
  }

  onAiSaveToJournal(content: string): void {
    this.aiReplyToJournal.emit(content);
  }

  onItemNote(content: string): void {
    this.noteToJournal.emit(content);
  }
}
