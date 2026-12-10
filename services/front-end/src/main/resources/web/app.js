import {element} from "./dom.js";
import {renderSetup} from "./setup.js";

const SECTIONS = [
    {id: "configuracion", label: "Configuración", render: view => renderSetup(view, () => {})}
];

function current() {
    const id = location.hash.slice(1);
    return SECTIONS.find(section => section.id === id) || SECTIONS[0];
}

function render() {
    const section = current();
    document.getElementById("sections").replaceChildren(...SECTIONS.map(item =>
        element("a", {href: "#" + item.id, "aria-current": item === section ? "page" : false}, item.label)));
    const view = document.getElementById("view");
    section.render(view);
}

addEventListener("hashchange", render);
render();
