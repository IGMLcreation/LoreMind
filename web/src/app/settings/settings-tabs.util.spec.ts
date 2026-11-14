import { describe, expect, it } from 'vitest';
import { SETTINGS_TABS, isSavedTab, resolveTab, visibleTabs } from './settings-tabs.util';

describe('onglets des paramètres', () => {
  it('propose tous les onglets sur le PC', () => {
    expect(visibleTabs(false)).toEqual(['general', 'ai', 'imports', 'data']);
  });

  it("ne propose pas les réglages de l'IA depuis une tablette", () => {
    expect(visibleTabs(true)).toEqual(['general', 'data']);
  });

  it("ouvre l'onglet demandé dans l'URL s'il est proposé", () => {
    expect(resolveTab('imports', SETTINGS_TABS)).toBe('imports');
    expect(resolveTab('data', visibleTabs(true))).toBe('data');
  });

  it('revient au premier onglet sinon', () => {
    expect(resolveTab(null, SETTINGS_TABS)).toBe('general');
    expect(resolveTab('inconnu', SETTINGS_TABS)).toBe('general');
    expect(resolveTab('ai', visibleTabs(true))).toBe('general');
  });

  it("sait quels onglets s'enregistrent avec le bouton", () => {
    expect(SETTINGS_TABS.filter(isSavedTab)).toEqual(['ai', 'imports']);
  });
});
