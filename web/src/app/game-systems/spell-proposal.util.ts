import { ProposedSpell } from '../services/spell.model';
import { SpellDraft } from './spell-catalog.util';

/**
 * Proposition de sorts à partir des règles : logique pure (sections à lire, découpage en
 * morceaux, ajout au catalogue).
 *
 * Règle d'or, comme pour les fiches : la proposition ne fait qu'AJOUTER. Un sort déjà dans
 * le catalogue n'est ni modifié ni remplacé.
 */

export interface RuleText {
  title: string;
  content: string;
}

/** Un morceau de règles lu en un appel. `part` / `parts` : sa place dans sa section. */
export interface ReadingChunk {
  title: string;
  text: string;
  part: number;
  parts: number;
}

/** Taille d'un morceau (le Core refuse au-delà de 12 000 caractères). */
export const MAX_CHUNK_CHARS = 8_000;

/** Mots qui signalent, dans un titre de section, des règles de magie ou une liste de sorts. */
const MAGIC_WORDS = ['magie', 'magic', 'sort', 'spell', 'incantation', 'grimoire', 'pouvoir', 'power', 'prière',
  'priere', 'prayer', 'rituel', 'ritual', 'arcane', 'miracle', 'enchantement', 'mage', 'wizard', 'sorcier', 'cantrip'];

/**
 * Mots qui signalent une section d'équipement : un parchemin ou une baguette permet de lancer un
 * sort, mais n'en est pas un. Ces sections ne sont pas cochées d'office (on peut les cocher).
 */
const ITEM_WORDS = ['équipement', 'equipement', 'equipment', 'objet', 'item', 'parchemin', 'scroll', 'baguette',
  'wand', 'potion', 'trésor', 'tresor', 'treasure', 'butin', 'loot'];

const key = (name: string | null | undefined): string => (name ?? '').trim().toLowerCase();

/** Le titre de cette section laisse-t-il penser qu'elle décrit des sorts ? */
export function looksLikeMagic(title: string): boolean {
  const lower = key(title);
  return MAGIC_WORDS.some(word => lower.includes(word)) && !ITEM_WORDS.some(word => lower.includes(word));
}

/** Sections cochées d'office : celles qui parlent de magie ; à défaut, aucune. */
export function suggestedSections(rules: RuleText[]): string[] {
  return rules.filter(r => looksLikeMagic(r.title)).map(r => r.title);
}

/**
 * Découpe un texte en morceaux d'au plus `max` caractères. On coupe de préférence avant un
 * titre markdown (un sort commence souvent par le sien), sinon à une ligne vide, sinon net :
 * un sort à cheval sur deux morceaux serait relevé à moitié.
 */
export function splitText(content: string, max = MAX_CHUNK_CHARS): string[] {
  const text = content.trim();
  if (!text) return [];
  if (text.length <= max) return [text];

  // Blocs insécables : un titre et ce qui le suit, jusqu'au titre suivant.
  const blocks: string[] = [];
  let current: string[] = [];
  for (const line of text.split('\n')) {
    if (/^#{1,6}\s/.test(line) && current.some(l => l.trim())) {
      blocks.push(current.join('\n').trim());
      current = [];
    }
    current.push(line);
  }
  if (current.some(l => l.trim())) blocks.push(current.join('\n').trim());

  // Un bloc trop long est recoupé aux lignes vides, puis net.
  const pieces = blocks.flatMap(block => block.length <= max ? [block] : splitOnBlankLines(block, max));

  const chunks: string[] = [];
  let buffer = '';
  for (const piece of pieces) {
    if (buffer && buffer.length + 2 + piece.length > max) {
      chunks.push(buffer);
      buffer = '';
    }
    buffer = buffer ? `${buffer}\n\n${piece}` : piece;
  }
  if (buffer) chunks.push(buffer);
  return chunks;
}

function splitOnBlankLines(block: string, max: number): string[] {
  const out: string[] = [];
  let buffer = '';
  for (let paragraph of block.split(/\n\s*\n/).map(p => p.trim()).filter(Boolean)) {
    if (buffer && buffer.length + 2 + paragraph.length > max) {
      out.push(buffer);
      buffer = '';
    }
    while (paragraph.length > max) {
      if (buffer) {
        out.push(buffer);
        buffer = '';
      }
      out.push(paragraph.slice(0, max));
      paragraph = paragraph.slice(max).trim();
    }
    if (paragraph) buffer = buffer ? `${buffer}\n\n${paragraph}` : paragraph;
  }
  if (buffer) out.push(buffer);
  return out;
}

/** Morceaux à lire pour ces sections, dans l'ordre du livre. */
export function chunksFor(rules: RuleText[], selected: ReadonlySet<string>, max = MAX_CHUNK_CHARS): ReadingChunk[] {
  return rules
    .filter(r => selected.has(r.title))
    .flatMap(r => {
      const texts = splitText(r.content, max);
      return texts.map((text, index) => ({ title: r.title, text, part: index + 1, parts: texts.length }));
    });
}

/** Le catalogue contient-il déjà un sort de ce nom (sans tenir compte de la casse) ? */
export function isInCatalogue(spells: { name: string }[], name: string): boolean {
  const wanted = key(name);
  return !!wanted && spells.some(s => key(s.name) === wanted);
}

/**
 * Ajoute au catalogue les sorts proposés qui n'y sont pas encore, à la suite, repliés. Aucun
 * sort existant n'est modifié, retiré ni déplacé.
 */
export function addProposedSpells(spells: SpellDraft[], proposals: ProposedSpell[]): SpellDraft[] {
  const out = [...spells];
  for (const p of proposals) {
    const name = p.name?.trim();
    if (!name || isInCatalogue(out, name)) continue;
    out.push({
      name,
      level: p.level ?? '',
      school: p.school ?? '',
      description: p.description ?? '',
      values: { ...(p.values ?? {}) },
      collapsed: true
    });
  }
  return out;
}
