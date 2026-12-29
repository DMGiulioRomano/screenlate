/*
 * The view of a whole Chinese sentence (WholeSentence.kt): its text with the reading over each character, and below it
 * its words in order. The app sends the text first and its words as it reads them, so what is not read yet is shown as
 * plain text.
 *
 * sentence, the state's `wholeSentence`:
 * {
 *   request: number,       which view the app's answers are for
 *   text: string,
 *   sections: [{ divisions: [[word, ...], ...] }],
 *                          the text's parts from its start, each with its likely divisions into words, the likeliest
 *                          first; word: { text, expression, reading, meaning, label, words, unknown }
 *   done: boolean,         nothing more will come
 *   byLength: boolean,     the words are only the longest ones
 *   message: string,       shown instead of the words
 *   listening: boolean,    the phone is reading the sentence
 *   translation: { loading } | { text, lang } | { error }
 *                          the automatic translation; missing when there is no translator
 * }
 * The view keeps in it what the user chose: `chosen` (division by section) and `opened` (expressions).
 */
const WholeSentenceView = (() => {
    const HAN = /[\p{Script=Han}〇]/u;
    const OTHER_RUNS = /[^\p{Script=Han}〇]+/gu;
    const ICONS = {
        open: '<svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M4 6h16M4 11h16M4 16h9"/><path d="M4 20.5h16" stroke-dasharray="3 2.6"/></svg>',
        stop: '<svg viewBox="0 0 24 24" width="22" height="22"><rect x="6.5" y="6.5" width="11" height="11" rx="1.5" fill="currentColor"/></svg>',
        share: '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="6.5" cy="12" r="2.6"/><circle cx="17" cy="6" r="2.6"/><circle cx="17" cy="18" r="2.6"/><path d="M8.8 10.7l5.9-3.4M8.8 13.3l5.9 3.4"/></svg>',
    };

    /**
     * @param page what the view uses of the page: lang, element(tag, class, text), iconButton(kind, svg, label),
     *   icons, syllableNodes(parts), labelOf(key), and the actions open(word), copy(text), share(text),
     *   listen(request, text) and redraw().
     */
    function view(sentence, page) {
        const { element } = page;
        const sections = (sentence.sections || []).map((section, index) => ({
            index,
            divisions: section.divisions,
            chosen: (sentence.chosen || {})[index] || 0,
        }));
        const article = element('article', 'whole-sentence');
        if (page.lang) article.lang = page.lang;
        article.append(text(sentence, sections, page), tools(sentence, page), element('div', 'sentence-translation'));
        drawTranslation(article, sentence, page);
        if (!sentence.done) {
            const loading = element('div', 'sentence-loading');
            loading.append(element('div', 'spinner'));
            article.append(loading);
        }
        if (sentence.message) article.append(element('div', 'message', sentence.message));
        if (sentence.byLength) article.append(element('div', 'sentence-hint', page.labelOf('wholeSentenceByLength')));
        for (const section of sections) {
            section.divisions[section.chosen].forEach((word, index) => {
                if (word.label) article.append(...expression(word, `${section.index}:${section.chosen}:${index}`, sentence, page));
                else if (word.expression || word.unknown) article.append(row(word, page));
            });
            if (section.divisions.length > 1) article.append(others(section, sentence, page));
        }
        return article;
    }

    /** The sentence, with readings as far as it has been read. */
    function text(sentence, sections, page) {
        const box = page.element('div', 'sentence-text');
        let length = 0;
        for (const section of sections) {
            for (const word of section.divisions[section.chosen]) {
                length += word.text.length;
                if (!word.expression) {
                    box.append(word.text);
                    continue;
                }
                const span = page.element('span', 'sentence-word');
                for (const [piece, parts] of segments(word, page.lang)) {
                    if (!parts) {
                        span.append(piece);
                        continue;
                    }
                    const ruby = page.element('ruby', null, piece);
                    const rt = page.element('rt');
                    rt.append(...page.syllableNodes(parts));
                    ruby.append(rt);
                    span.append(ruby);
                }
                box.append(span);
            }
        }
        const rest = sentence.text.slice(length);
        if (rest) box.append(rest);
        return box;
    }

    /** The word as HeadwordReading.segments, also where it has more than Chinese characters (T恤, an idiom's comma). */
    function segments(word, lang) {
        const own = HeadwordReading.inSentence(lang, word.text, word.expression, word.reading) || [[word.text, null]];
        const characters = [...word.text];
        const written = characters.filter(character => HAN.test(character));
        if (own.length > 1 || written.length === characters.length || !word.reading) return own;
        // Letters stand in the reading as they do in the word: Txù, kǎlāOK.
        let reading = word.reading;
        for (const run of word.text.match(OTHER_RUNS)) reading = reading.replace(run.trim(), ' ');
        const sounds = (HeadwordReading.syllables(lang, reading) || []).filter(part => part.tone);
        if (sounds.length !== written.length) return own;
        return word.text.match(/[\p{Script=Han}〇]|[^\p{Script=Han}〇]+/gu)
            .map(piece => (HAN.test(piece) ? [piece, [sounds.shift()]] : [piece, null]));
    }

    function tools(sentence, page) {
        const box = page.element('div', 'sentence-tools');
        const listen = page.iconButton('listen', '', '');
        listen.addEventListener('click', () => page.listen(sentence.request, sentence.text));
        const copy = page.iconButton('copy', page.icons.copy, page.labelOf('copySentence'));
        copy.addEventListener('click', () => page.copy(sentence.text));
        const share = page.iconButton('share', ICONS.share, page.labelOf('wholeSentenceShare'));
        share.addEventListener('click', () => page.share(sentence.text));
        box.append(listen, copy, share);
        drawListening(box, sentence, page);
        return box;
    }

    /** Shows in [parent] whether the sentence is being read aloud. */
    function drawListening(parent, sentence, page) {
        const button = parent.querySelector('.action-listen');
        const listening = Boolean(sentence.listening);
        button.innerHTML = listening ? ICONS.stop : page.icons.audio;
        button.setAttribute('aria-label', page.labelOf(listening ? 'wholeSentenceStop' : 'wholeSentenceListen'));
        button.setAttribute('aria-pressed', String(listening));
    }

    /**
     * Shows the translation in its block in [parent]. Only this block changes, so a translation that comes late moves
     * nothing the user is doing with the words. It always says that it is automatic.
     */
    function drawTranslation(parent, sentence, page) {
        const { element } = page;
        const box = parent.querySelector('.sentence-translation');
        const translation = sentence.translation;
        box.hidden = !translation;
        if (!translation) {
            box.replaceChildren();
            return;
        }
        const head = element('div', 'sentence-translation-head');
        head.append(element('span', 'chip', page.labelOf('wholeSentenceTranslation')));
        if (translation.loading) {
            const loading = element('div', 'translation-loading');
            loading.append(element('div', 'spinner'), element('span', null, page.labelOf('translating')));
            box.replaceChildren(head, loading);
            return;
        }
        if (translation.error) {
            box.replaceChildren(head, element('div', 'translation-error', translation.error));
            return;
        }
        const copy = page.iconButton('copy-translation', page.icons.copy, page.labelOf('wholeSentenceCopyTranslation'));
        copy.addEventListener('click', () => page.copy(translation.text));
        head.append(copy);
        const text = element('div', 'sentence-translation-text', translation.text);
        if (translation.lang) text.lang = translation.lang;
        box.replaceChildren(head, text);
    }

    /** A word with its reading and first meaning; a tap opens its entry, or calls [action]. */
    function row(word, page, action = () => page.open(word)) {
        const { element } = page;
        const node = element(word.unknown ? 'div' : 'button', 'sentence-row');
        node.append(element('span', 'sentence-row-word', word.text));
        if (word.unknown) {
            node.append(element('span', 'sentence-row-meaning', page.labelOf('wholeSentenceUnknown')));
            return node;
        }
        if (word.reading) {
            const reading = element('span', 'sentence-row-reading');
            const parts = HeadwordReading.syllables(page.lang, word.reading);
            reading.append(...(parts ? page.syllableNodes(parts) : [word.reading]));
            node.append(reading);
        }
        if (word.label) node.append(element('span', 'sentence-label', page.labelOf(`wholeSentence_${word.label}`)));
        if (word.meaning) node.append(element('span', 'sentence-row-meaning', word.meaning));
        node.addEventListener('click', action);
        return node;
    }

    /** An expression: its row, which shows and hides its single words. */
    function expression(word, key, sentence, page) {
        const words = page.element('div', 'sentence-expression-words');
        const open = page.element('button', 'message-link sentence-open', page.labelOf('wholeSentenceOpen'));
        open.addEventListener('click', () => page.open(word));
        words.append(...(word.words || []).filter(part => part.expression || part.unknown).map(part => row(part, page)), open);
        const opened = sentence.opened || (sentence.opened = {});
        const head = row(word, page, () => {
            opened[key] = !opened[key];
            draw();
        });
        const draw = () => {
            words.hidden = !opened[key];
            head.setAttribute('aria-expanded', String(!words.hidden));
        };
        draw();
        return [head, words];
    }

    /** The other likely divisions of a section; a tap puts one in the place of the one shown. */
    function others(section, sentence, page) {
        const line = page.element('div', 'sentence-divisions', page.labelOf('wholeSentenceOr'));
        section.divisions.forEach((words, index) => {
            if (index === section.chosen) return;
            const button = page.element('button', 'sentence-division', words.map(word => word.text).join(' · '));
            button.addEventListener('click', () => {
                sentence.chosen = Object.assign({}, sentence.chosen, { [section.index]: index });
                page.redraw();
            });
            line.append(button);
        });
        return line;
    }

    return { view, drawListening, drawTranslation, icon: ICONS.open };
})();
