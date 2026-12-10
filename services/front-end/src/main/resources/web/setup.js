import {api, element} from "./dom.js";

const GIB = 1024 ** 3;

const PREREQUISITES = {
    "docker-client": {label: "Docker instalado", action: "Instala Docker Desktop (Windows y macOS) o Docker Engine (Linux) y vuelve a comprobar."},
    "docker-daemon": {label: "Docker en marcha", action: "Abre Docker Desktop, o arranca el servicio de Docker, y espera a que diga que está en marcha."},
    "compose": {label: "Docker Compose v2", action: "Actualiza Docker: Compose v2 viene incluido como «docker compose»."},
    "peer-port": {label: "Puerto del grupo libre", action: "Cierra el programa que usa el puerto {value} o cambia TARANTINO_PEER_PORT, y abre Query Tarantino de nuevo."},
    "memory": {label: "Memoria suficiente", action: "Este equipo tiene {gib} GiB: un nodo necesita cuatro veces la memoria de un worker. Elige otro equipo para los nodos."},
    "disk": {label: "Disco libre", action: "Quedan {gib} GiB libres: hacen falta 20 GiB para Docker y el corpus. Libera espacio."},
    "lan-address": {label: "Conectado a la red local", action: "Conecta el equipo a la red del laboratorio, o indica su dirección con TARANTINO_LAN_ADDRESS."}
};

const IN_BYTES = ["memory", "disk"];

function describe(prerequisite) {
    const known = PREREQUISITES[prerequisite.name] || {label: prerequisite.name, action: ""};
    const gib = IN_BYTES.includes(prerequisite.name) ? (Number(prerequisite.value) / GIB).toFixed(1) : "";
    const action = known.action.replace("{value}", prerequisite.value ?? "").replace("{gib}", gib);
    return {label: known.label, action, shown: gib ? gib + " GiB" : prerequisite.value ?? ""};
}

function prerequisiteRow(prerequisite) {
    const {label, action, shown} = describe(prerequisite);
    return element("li", {class: prerequisite.met ? "check met" : "check unmet"},
        element("span", {class: "mark", "aria-hidden": "true"}, prerequisite.met ? "✓" : "!"),
        element("div", {},
            element("strong", {}, label),
            prerequisite.met ? element("span", {class: "value"}, shown) : element("p", {}, action)));
}

export async function renderSetup(view, next) {
    view.replaceChildren(element("section", {class: "panel"}, element("h1", {}, "Comprobando este equipo"), element("p", {class: "muted"}, "Un momento…")));
    let prerequisites;
    try {
        prerequisites = (await api("/api/prerequisites")).prerequisites;
    } catch (failure) {
        view.replaceChildren(element("section", {class: "panel"}, element("h1", {}, "No se pudo comprobar el equipo"), element("p", {}, failure.message),
            element("button", {onclick: () => renderSetup(view, next)}, "Reintentar")));
        return;
    }
    const ready = prerequisites.every(prerequisite => prerequisite.met);
    view.replaceChildren(element("section", {class: "panel"},
        element("h1", {}, ready ? "Este equipo está listo" : "Antes de empezar"),
        element("ul", {class: "checks"}, prerequisites.map(prerequisiteRow)),
        element("div", {class: "actions"},
            element("button", {class: ready ? "secondary" : "primary", onclick: () => renderSetup(view, next)}, "Reintentar"),
            ready ? element("button", {class: "primary", onclick: next}, "Configurar este equipo") : null)));
}
