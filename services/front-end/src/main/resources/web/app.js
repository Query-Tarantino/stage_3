import {api, element} from "./dom.js";
import {renderSetup} from "./setup.js";
import {renderGroup} from "./group.js";
import {renderCatalog, renderReader} from "./library.js";
import {renderCluster} from "./cluster.js";
import {renderBenchmark} from "./benchmark.js";

async function renderConfiguration(view) {
    const state = await api("/api/group").catch(() => null);
    if (state && state.group) return renderGroup(view);
    let stop = () => {};
    renderSetup(view, () => {
        if (view.isConnected) stop = renderGroup(view);
    });
    return () => stop();
}

const SECTIONS = [
    {id: "configuracion", label: "Configuración", render: renderConfiguration},
    {id: "cluster", label: "Clúster y roles", render: renderCluster},
    {id: "benchmark", label: "Benchmark", render: renderBenchmark},
    {id: "biblioteca", label: "Biblioteca", render: (view, bookId) => bookId ? renderReader(view, bookId) : renderCatalog(view)}
];

let leave = () => {};

function route() {
    const [id, argument] = location.hash.slice(1).split("/");
    return {section: SECTIONS.find(section => section.id === id) || SECTIONS[0], argument};
}

async function render() {
    leave();
    leave = () => {};
    const {section, argument} = route();
    document.getElementById("sections").replaceChildren(...SECTIONS.map(item =>
        element("a", {href: "#" + item.id, "aria-current": item === section ? "page" : false}, item.label)));
    const view = element("div", {});
    document.getElementById("view").replaceChildren(view);
    const stop = await section.render(view, argument);
    if (typeof stop !== "function") return;
    if (view.isConnected) leave = stop;
    else stop();
}

addEventListener("hashchange", render);
render();
