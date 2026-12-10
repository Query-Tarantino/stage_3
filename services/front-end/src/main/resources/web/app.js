import {api, element} from "./dom.js";
import {renderSetup} from "./setup.js";
import {renderGroup} from "./group.js";

async function renderConfiguration(view) {
    const state = await api("/api/group").catch(() => null);
    if (state && state.group) return renderGroup(view);
    let stop = () => {};
    renderSetup(view, () => {
        stop = renderGroup(view);
    });
    return () => stop();
}

const SECTIONS = [
    {id: "configuracion", label: "Configuración", render: renderConfiguration}
];

let leave = () => {};

function current() {
    const id = location.hash.slice(1);
    return SECTIONS.find(section => section.id === id) || SECTIONS[0];
}

async function render() {
    leave();
    leave = () => {};
    const section = current();
    document.getElementById("sections").replaceChildren(...SECTIONS.map(item =>
        element("a", {href: "#" + item.id, "aria-current": item === section ? "page" : false}, item.label)));
    const stop = await section.render(document.getElementById("view"));
    if (typeof stop === "function") leave = stop;
}

addEventListener("hashchange", render);
render();
