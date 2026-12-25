use std::io::Write;
use std::process::ExitCode;

use dicebear_core::{Avatar, Style};
use serde_json::json;

const STYLE_DEFINITION: &str = include_str!("../style/plantaludum-avatar-style.json");
const STYLE_VERSION: &str = env!("CARGO_PKG_VERSION");
const SEED_OPTION: &str = "--seed=";
const SVG_ROOT_START: &str = "<svg ";
const XLINK_NAMESPACE: &str = "xmlns:xlink=\"http://www.w3.org/1999/xlink\"";
const USAGE: &str = "usage: plantaludum-avatar generate --seed=<seed> | plantaludum-avatar style-version";

fn main() -> ExitCode {
    let arguments: Vec<String> = std::env::args().skip(1).collect();
    match run(&arguments) {
        Ok(output) => match std::io::stdout().write_all(output.as_bytes()) {
            Ok(()) => ExitCode::SUCCESS,
            Err(error) => fail(&format!("cannot write the output: {error}")),
        },
        Err(message) => fail(&message),
    }
}

fn fail(message: &str) -> ExitCode {
    eprintln!("plantaludum-avatar: {message}");
    ExitCode::FAILURE
}

fn run(arguments: &[String]) -> Result<String, String> {
    match arguments {
        [command] if command == "style-version" => Ok(STYLE_VERSION.to_string()),
        [command, option] if command == "generate" => {
            // The seed is read from the same argument as its option name, so that a seed
            // starting with `-` is never read as another option.
            let seed = option
                .strip_prefix(SEED_OPTION)
                .ok_or_else(|| format!("unknown option of generate. {USAGE}"))?;
            generate(seed)
        }
        _ => Err(format!("unknown command. {USAGE}")),
    }
}

fn generate(seed: &str) -> Result<String, String> {
    let style = Style::from_str(STYLE_DEFINITION)
        .map_err(|error| format!("the embedded style is not valid: {error}"))?;
    // Only the seed is given: without a size, the SVG scales to its container.
    let avatar = Avatar::new(&style, json!({ "seed": seed }))
        .map_err(|error| format!("the avatar cannot be generated: {error}"))?;
    with_xlink_references(avatar.to_svg())
}

/// Writes every `href` reference of the SVG as `xlink:href`.
///
/// DiceBear draws each component with `<use href="#id">`, the SVG 2 form. Some renderers, Skia
/// among them, only follow the SVG 1.1 form `xlink:href` and would draw the background alone.
/// Browsers follow both forms, so the image is the same everywhere.
fn with_xlink_references(svg: &str) -> Result<String, String> {
    let attributes = svg
        .strip_prefix(SVG_ROOT_START)
        .ok_or("the generated avatar is not an SVG document")?;
    Ok(format!("{SVG_ROOT_START}{XLINK_NAMESPACE} {}", attributes.replace(" href=\"", " xlink:href=\"")))
}
