//! The committed pack payloads (`language-data/seed/artifacts/`) load in the core and behave sensibly: the word
//! lists built from open text (language-data/README.md) are large enough to suggest, predict and, in English,
//! autocorrect, without rewriting words that are right. Not reviewed by native speakers, so the am / ti / om checks
//! stick to very common words.
use std::path::PathBuf;
use std::sync::Arc;

use qal_keyboard_core::langid::{LangIdDetector, LangTag};
use qal_keyboard_core::lexicon::Lexicon;
use qal_keyboard_core::ranker::{
    AutocorrectAction, AutocorrectDecision, Ranker, MIN_AUTOCORRECT_LEXICON_WORDS,
};

fn read(name: &str) -> Vec<u8> {
    let p = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../language-data/seed/artifacts")
        .join(name);
    std::fs::read(&p).unwrap_or_else(|e| panic!("{}: {e}", p.display()))
}

fn lexicon(lang: &str) -> Arc<Lexicon> {
    Lexicon::from_bytes(read(&format!("{lang}.lexicon.qlx"))).expect("lexicon")
}

fn ranker(lang: &str) -> Arc<Ranker> {
    let r = Ranker::new(lexicon(lang));
    r.load_bigrams(read(&format!("{lang}.bigrams.qbg")))
        .expect("bigrams");
    r
}

/// English as the keyboard runs it: the Afaan Oromoo words guard it (a word valid there is never corrected).
fn english() -> Arc<Ranker> {
    let r = ranker("en");
    r.set_guard_lexicons(vec![lexicon("om")]);
    r
}

#[test]
fn lexicons_and_bigrams_load_and_answer() {
    for (lang, at_least, prefix, word) in [
        ("am", 50_000, "ኢትዮ", "ኢትዮጵያ"),
        ("ti", 30_000, "ኤርት", "ኤርትራ"),
        ("om", 30_000, "Orom", "Oromoo"),
        ("en", 60_000, "beaut", "beautiful"),
    ] {
        let lex = lexicon(lang);
        assert!(
            lex.base_word_count() >= at_least,
            "{lang}: only {} words",
            lex.base_word_count()
        );
        assert!(lex.contains(word.to_string()), "{lang}: {word}");
        assert!(
            lex.suggest(prefix.to_string(), 5)
                .iter()
                .any(|m| m.word == word),
            "{lang}: {prefix} does not offer {word}"
        );
        assert!(!ranker(lang).next_words(word.to_string(), 3).is_empty());
    }
}

#[test]
fn everyday_words_are_known() {
    for (lang, words) in [
        ("am", "ሰላም ነው እና ግን ዛሬ ቤት ሰው እናት አመሰግናለሁ"),
        ("ti", "ሰላም እዩ ናይ ከመይ ሎሚ ቤት ሰብ"),
        ("om", "akkam nagaa galatoomi bishaan mana baay'ee har'a"),
        (
            "en",
            "hello thanks don't I'm Ethiopia Addis Ababa colour color Monday injera",
        ),
    ] {
        let lex = lexicon(lang);
        for w in words.split_whitespace() {
            assert!(lex.contains(w.to_string()), "{lang}: {w} is missing");
        }
    }
}

#[test]
fn next_word_predictions_make_sense() {
    let next = |lang: &str, w: &str| -> Vec<String> {
        ranker(lang)
            .next_words(w.to_string(), 8)
            .into_iter()
            .map(|c| c.text)
            .collect()
    };
    assert!(next("en", "thank").contains(&"you".to_string()));
    assert!(next("en", "good").contains(&"morning".to_string()));
    assert!(next("am", "አዲስ").contains(&"አበባ".to_string()));
}

fn decide(r: &Ranker, typed: &str) -> AutocorrectDecision {
    r.autocorrect(typed.to_string(), None, false)
}

fn applied(d: &AutocorrectDecision) -> Option<&str> {
    d.replacement
        .as_deref()
        .filter(|_| d.action == AutocorrectAction::Apply)
}

#[test]
fn english_corrects_common_typos() {
    assert!(lexicon("en").base_word_count() >= MIN_AUTOCORRECT_LEXICON_WORDS);
    let r = english();
    let typos = [
        ("teh", "the"),
        ("thnak", "thank"),
        ("dont", "don't"),
        ("thats", "that's"),
        ("recieve", "receive"),
        ("becuase", "because"),
        ("peopel", "people"),
        ("freind", "friend"),
        ("wiht", "with"),
        ("goign", "going"),
        ("tomorow", "tomorrow"),
        ("keybaord", "keyboard"),
    ];
    let wrong: Vec<String> = typos
        .iter()
        .filter_map(|(typed, want)| {
            let d = decide(&r, typed);
            (applied(&d) != Some(want)).then(|| {
                format!(
                    "{typed} -> {:?} {:?} {:.2}",
                    d.replacement, d.action, d.confidence
                )
            })
        })
        .collect();
    // Frequencies are estimates: a couple of the less common ones may stay a suggestion, none may go wrong.
    assert!(wrong.len() <= 2, "not corrected: {wrong:?}");
    for (typed, want) in typos {
        if let Some(got) = applied(&decide(&r, typed)) {
            assert_eq!(got, want, "{typed}");
        }
    }
}

#[test]
fn english_leaves_valid_words_names_and_chat_alone() {
    let r = english();
    let words = "cant thee dont' god dad cat bag bus cell hell lol gonna wanna selam injera birr teff habesha \
                 Zekey Abebe Kebede Almaz Tigist kitfo shiro meskel akkam nagaa mana";
    let rewritten: Vec<(&str, String)> = words
        .split_whitespace()
        .filter_map(|w| {
            applied(&r.autocorrect(w.to_string(), None, true)).map(|got| (w, got.to_string()))
        })
        .collect();
    assert!(rewritten.is_empty(), "rewritten: {rewritten:?}");
}

#[test]
fn langid_seed_loads_and_separates_scripts() {
    let det = LangIdDetector::from_bytes(read("mul.langid.qlid")).expect("langid model");
    let d = det.detect_word("ሰላም".to_string(), vec![], vec![]);
    assert!(matches!(
        d.candidates.first().map(|c| c.lang),
        Some(LangTag::Am | LangTag::Ti)
    ));
}
