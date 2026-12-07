use dioxus::prelude::*;

#[component]
fn Probe() -> Element {
    let mut n = use_signal(|| 1);
    rsx! { div { class: "x", onclick: move |_| n += 1, "hi {n}" } }
}

fn main() {
    eprintln!("probe: start");
    let html = dioxus_ssr::render_element(rsx! { Probe {} });
    println!("html={}", html);
}
