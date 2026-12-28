/*
 * The sites of the "Sites" button of Chinese entries. The page only builds their addresses: nothing is requested, not
 * even an icon, and a site opens in the browser when its name is tapped.
 */
const ChineseSites = (() => {
    const CHARACTER = /^\p{Script=Han}$/u;

    /** [{ name, detail, url }] for a word or character; `detail` is the label key of what the site is for. */
    function of(word) {
        const query = encodeURIComponent(word);
        return [
            {
                name: 'Dong Chinese',
                detail: 'siteDongChinese',
                url: `https://www.dong-chinese.com/${CHARACTER.test(word) ? 'wiki' : 'dictionary/search'}/${query}`,
            },
            {
                name: 'MDBG',
                detail: 'siteMdbg',
                url: `https://www.mdbg.net/chinese/dictionary?page=worddict&wdrst=0&wdqb=${query}`,
            },
            {
                name: 'Chinese Grammar Wiki',
                detail: 'siteGrammar',
                url: `https://resources.allsetlearning.com/chinese/grammar/index.php?search=${query}`,
            },
            {
                name: 'Tatoeba',
                detail: 'siteTatoeba',
                url: `https://tatoeba.org/it/sentences/search?from=cmn&to=ita&query=${query}`,
            },
        ];
    }

    return { of };
})();
