package com.loremind.application.gamesystemcontext;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Langue dans laquelle un passage de règles est rédigé, d'après ses mots outils.
 * <p>
 * L'onglet français des règles peut contenir du texte anglais (livre importé en version
 * originale), et l'inverse : le champ dans lequel un texte est rangé ne dit pas sa langue.
 * Un passage trop court, ou partagé entre les deux langues, reste indéterminé.
 */
final class RulesLanguage {

    static final String FRENCH = "fr";
    static final String ENGLISH = "en";

    /** En dessous, le passage (un tableau de chiffres, trois mots) ne permet pas de trancher. */
    static final int MIN_MARKERS = 5;

    /** Mots outils propres à une langue : « a », « on », « plus » ou « or » sont écartés. */
    private static final Set<String> FRENCH_WORDS = Set.of(
            "le", "la", "les", "de", "des", "une", "un", "du", "au", "aux", "et", "est", "sont", "dans",
            "pour", "que", "qui", "avec", "vous", "votre", "vos", "sur", "pas", "ce", "cette", "ces",
            "ou", "par", "peut", "ne", "se", "leur", "leurs", "chaque", "lorsque", "à", "il", "elle",
            "ils", "mais", "être");
    private static final Set<String> ENGLISH_WORDS = Set.of(
            "the", "of", "and", "to", "is", "in", "you", "your", "that", "with", "for", "it", "as",
            "can", "are", "be", "this", "when", "at", "from", "by", "not", "each", "may", "any", "if",
            "must", "has", "have", "their", "they", "will", "which");

    private static final Pattern WORD = Pattern.compile("\\p{L}+");

    private RulesLanguage() {}

    /** {@code fr} ou {@code en} si l'une des deux domine nettement, sinon rien. */
    static Optional<String> detect(String text) {
        if (text == null) return Optional.empty();
        int french = 0;
        int english = 0;
        Matcher matcher = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String word = matcher.group();
            if (FRENCH_WORDS.contains(word)) french++;
            else if (ENGLISH_WORDS.contains(word)) english++;
        }
        if (french + english < MIN_MARKERS) return Optional.empty();
        if (french * 2 >= english * 3) return Optional.of(FRENCH);
        if (english * 2 >= french * 3) return Optional.of(ENGLISH);
        return Optional.empty();
    }

    /** Langue de l'interface ramenée à {@code fr} ou {@code en} ({@code fr} par défaut). */
    static String of(String language) {
        return ENGLISH.equalsIgnoreCase(language) ? ENGLISH : FRENCH;
    }
}
