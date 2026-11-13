package com.loremind.application.gamesystemcontext;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RulesLanguageTest {

    @Test
    void detect_reconnaitLeFrancaisEtLAnglais() {
        assertThat(RulesLanguage.detect(
                "Lorsque vous attaquez, lancez les dés de votre arme et ajoutez le bonus de la caractéristique."))
                .contains("fr");
        assertThat(RulesLanguage.detect(
                "When you attack, roll the dice of your weapon and add the bonus of the matching stat to the total."))
                .contains("en");
    }

    @Test
    void detect_neTranchePasUnPassageTropCourtOuPartage() {
        assertThat(RulesLanguage.detect(null)).isEmpty();
        assertThat(RulesLanguage.detect("1d6 | 2d6 | 3d6")).isEmpty();
        assertThat(RulesLanguage.detect("Une nuit complète.")).isEmpty();
        // Autant de mots outils de chaque langue : aucune ne domine.
        assertThat(RulesLanguage.detect("le la les des une the of and to is")).isEmpty();
    }

    @Test
    void detect_uneLangueDominanteLEmporteSurQuelquesMotsDeLAutre() {
        assertThat(RulesLanguage.detect(
                "Combat. On your turn you can move and attack with the weapon that is in your hand. "
                        + "Voir aussi la section des réactions."))
                .contains("en");
    }

    @Test
    void of_rameneLaLangueDeLInterfaceAFrOuEn() {
        assertThat(RulesLanguage.of("EN")).isEqualTo("en");
        assertThat(RulesLanguage.of("fr")).isEqualTo("fr");
        assertThat(RulesLanguage.of(null)).isEqualTo("fr");
        assertThat(RulesLanguage.of("de")).isEqualTo("fr");
    }
}
