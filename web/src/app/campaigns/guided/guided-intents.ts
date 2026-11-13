/**
 * Aide au choix d'une méthode guidée : le MJ débutant ne sait pas ce qu'est un « donjon en
 * 5 salles », mais il sait quel genre de séance il veut. Chaque intention désigne la
 * méthode qui lui répond ; ses textes sont sous `guided.intents.<id>.label|why`.
 */
export interface GuidedIntent {
  id: string;
  /** Identifiant de la méthode conseillée (`GuidedMethod.id`). */
  method: string;
}

export const GUIDED_INTENTS: GuidedIntent[] = [
  { id: 'first', method: 'five-room' },
  { id: 'mystery', method: 'investigation' },
  { id: 'threat', method: 'villain-plan' },
  // Dans le doute : la méthode la plus simple, qui marche avec n'importe quel lieu.
  { id: 'unsure', method: 'five-room' }
];

export function findGuidedIntent(id: string | null): GuidedIntent | undefined {
  return GUIDED_INTENTS.find(i => i.id === id);
}
