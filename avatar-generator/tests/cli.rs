use std::process::{Command, Output};

const REFERENCE_SEED: &str = "6f1c2a9e-3b47-4d8a-9c15-0e7d2b4a8f31";
const REFERENCE_SVG: &[u8] = include_bytes!("fixtures/reference.svg");

fn run(arguments: &[&str]) -> Output {
    Command::new(env!("CARGO_BIN_EXE_plantaludum-avatar"))
        .args(arguments)
        .output()
        .expect("the program starts")
}

fn generate(seed: &str) -> Vec<u8> {
    let output = run(&["generate", &format!("--seed={seed}")]);
    assert!(output.status.success(), "generate fails for the seed {seed}");
    output.stdout
}

#[test]
fn same_seed_gives_the_same_svg() {
    assert_eq!(generate("alice"), generate("alice"));
}

#[test]
fn two_seeds_give_two_svg() {
    assert_ne!(generate("alice"), generate("bob"));
}

#[test]
fn output_is_an_svg() {
    assert!(generate("alice").starts_with(b"<svg"));
}

#[test]
fn seed_starting_with_a_dash_is_accepted() {
    assert!(generate("-rf").starts_with(b"<svg"));
    assert!(generate("--seed=x").starts_with(b"<svg"));
}

/// The fixture is the output of the DiceBear CLI. The program gives the same document, with its
/// references written as `xlink:href`.
#[test]
fn output_matches_the_dicebear_cli_with_xlink_references() {
    let reference = String::from_utf8(REFERENCE_SVG.to_vec()).expect("the fixture is UTF-8");
    assert!(reference.contains("<use href=\"#"), "the fixture no longer uses plain href references");
    let expected = reference
        .replacen("<svg ", "<svg xmlns:xlink=\"http://www.w3.org/1999/xlink\" ", 1)
        .replace("<use href=\"#", "<use xlink:href=\"#");

    assert_eq!(String::from_utf8(generate(REFERENCE_SEED)).unwrap(), expected);
}

#[test]
fn every_reference_is_an_xlink_reference() {
    let svg = String::from_utf8(generate("alice")).unwrap();

    assert!(svg.contains("xmlns:xlink=\"http://www.w3.org/1999/xlink\""));
    assert!(svg.contains("<use xlink:href=\"#"));
    assert!(!svg.contains(" href=\""));
}

#[test]
fn style_version_is_the_crate_version() {
    let output = run(&["style-version"]);
    assert!(output.status.success());
    assert_eq!(output.stdout, env!("CARGO_PKG_VERSION").as_bytes());
}

#[test]
fn unknown_command_fails() {
    for arguments in [&["render"][..], &[][..], &["generate"][..], &["generate", "alice"][..]] {
        let output = run(arguments);
        assert!(!output.status.success());
        assert!(output.stdout.is_empty());
        assert!(!output.stderr.is_empty());
    }
}
