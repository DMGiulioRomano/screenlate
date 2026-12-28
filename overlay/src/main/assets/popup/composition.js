/*
 * What a Chinese character is made of (CharacterComposition.kt), above the entries of the character dictionaries. Data
 * that is missing is left out. A part opens its own view on top, from which the back button returns.
 */
const CompositionCard = (() => {
    /**
     * @param kanji the state's character with its `composition`; null is returned without one.
     * @param page what the card uses of the page: element(tag, class, text), readings(pinyin, lang), labelOf(key) and
     *   open(character).
     */
    function view(kanji, page) {
        const { element, labelOf } = page;
        const composition = kanji.composition;
        if (!composition) return null;
        const parts = composition.parts;
        const isPart = other => parts.some(part => part.character === other.character);
        const isMeaning = other => Boolean(composition.meaning) && composition.meaning.character === other.character;
        const isSound = other => Boolean(composition.sound) && composition.sound.character === other.character;

        const card = element('section', 'dictionary composition');
        card.append(element('div', 'dictionary-name', labelOf('composition')));

        const row = (key, ...values) => {
            const line = element('div', 'kanji-row');
            line.append(element('span', 'kanji-label', labelOf(key)));
            const column = element('div', 'composition-values');
            column.append(...values);
            line.append(column);
            card.append(line);
        };
        const text = value => element('div', 'composition-value', value);

        function glyph(other) {
            // The character's own view is already open.
            if (other.character === kanji.character) return element('span', 'composition-character', other.character);
            const button = element('button', 'composition-character', other.character);
            button.addEventListener('click', () => page.open(other.character));
            return button;
        }

        /** The reading and the meaning of a character, as far as they are known. */
        function description(other) {
            const nodes = [];
            if (other.pinyin) nodes.push(page.readings(other.pinyin, kanji.lang));
            if (other.definition) nodes.push(element('span', 'composition-definition', other.definition));
            return nodes;
        }

        function role(key, value) {
            const chip = element('span', 'composition-role', labelOf(key));
            if (value) chip.append(': ', value);
            return chip;
        }

        function character(other, details, roles) {
            const line = element('div', 'composition-value');
            line.append(glyph(other));
            if (other.count > 1) line.append(element('span', 'composition-count', `×${other.count}`));
            if (details) line.append(...description(other));
            line.append(...roles);
            return line;
        }

        function part(other) {
            const roles = [];
            if (isMeaning(other)) roles.push(role('compositionMeaning', composition.hint));
            if (isSound(other)) roles.push(role('compositionSound', other.pinyin && page.readings(other.pinyin, kanji.lang)));
            return character(other, true, roles);
        }

        // The entries of a character dictionary say it better.
        const own = (kanji.entries || []).length ? [] : description(composition.character);
        if (own.length) {
            const line = element('div', 'composition-own');
            own.forEach((node, i) => line.append(...(i ? [' ', node] : [node])));
            card.append(line);
        }
        if (composition.radical) {
            const radical = Object.assign({}, composition.radical, { count: 1 });
            const known = isPart(radical) || radical.character === kanji.character;
            row('compositionRadical', character(radical, !known, []));
        }
        if (parts.length) {
            const lines = parts.map(part);
            if (composition.partsMissing) lines.push(element('div', 'composition-value composition-missing', labelOf('compositionPartsMissing')));
            row('compositionParts', ...lines);
        }
        if (composition.type) row('compositionType', text(labelOf(`compositionType_${composition.type}`)));
        // A simplified character can owe its meaning or sound to a part of the traditional one.
        if (composition.meaning && !isPart(composition.meaning)) {
            const hint = composition.hint ? [role('compositionMeaning', composition.hint)] : [];
            row('compositionMeaning', character(composition.meaning, true, hint));
        }
        if (composition.sound && !isPart(composition.sound)) {
            row('compositionSound', character(composition.sound, true, []));
        }
        // With a part for the meaning, the explanation is that meaning and stands next to the part.
        if (composition.hint && !composition.meaning) row('compositionHint', text(composition.hint));
        return card;
    }

    return { view };
})();
