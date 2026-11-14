/** Onglets de l'écran Paramètres. */
export type SettingsTab = 'general' | 'ai' | 'imports' | 'data';

export const SETTINGS_TABS: SettingsTab[] = ['general', 'ai', 'imports', 'data'];

/**
 * Onglets proposés. Depuis une tablette (accès distant), les réglages de l'IA restent
 * réservés au PC : seuls « Général » et « Données » sont montrés.
 */
export function visibleTabs(remoteDevice: boolean): SettingsTab[] {
  return remoteDevice ? ['general', 'data'] : SETTINGS_TABS;
}

/** Onglet demandé (paramètre `?tab=` de l'URL) s'il est proposé, sinon le premier. */
export function resolveTab(param: string | null | undefined, tabs: SettingsTab[]): SettingsTab {
  return tabs.find(tab => tab === param) ?? tabs[0];
}

/** Onglets dont les réglages s'enregistrent avec le bouton « Enregistrer ». */
export function isSavedTab(tab: SettingsTab): boolean {
  return tab === 'ai' || tab === 'imports';
}
