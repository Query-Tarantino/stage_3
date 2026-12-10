import {api, element} from "./dom.js";

const ROLES = [
    {role: "crawler", title: "Crawler · Explorador", text: "Descarga libros y guarda sus copias. Sin un crawler activo, dejan de entrar libros nuevos."},
    {role: "indexer", title: "Indexer · Archivista", text: "Convierte libros descargados en un índice consultable. Sin un indexer activo, los libros nuevos quedan pendientes de aparecer en las búsquedas."},
    {role: "query", title: "Query · Bibliotecario", text: "Atiende búsquedas sobre el índice publicado. El gateway necesita al menos una instancia preparada para servirlas."}
];

function roleState(worker, role) {
    const assigned = worker.roles_assigned.includes(role);
    const active = worker.roles_active.includes(role);
    if (assigned && active) return {label: "activo", tone: "taken"};
    if (assigned) return {label: "asignado · arrancando", tone: "pending"};
    if (active) return {label: "retirándose", tone: "pending"};
    return {label: "libre", tone: "free"};
}

function toggled(worker, role) {
    return worker.roles_assigned.includes(role)
        ? worker.roles_assigned.filter(current => current !== role)
        : [...worker.roles_assigned, role];
}

function roleCard(worker, entry, needed, act) {
    const state = roleState(worker, entry.role);
    const mine = worker.roles_assigned.includes(entry.role);
    return element("li", {class: `seat role ${state.tone}`},
        element("header", {},
            element("strong", {}, entry.title),
            element("span", {class: "badge"}, state.label)),
        needed.includes(entry.role) ? element("p", {class: "needed"}, "Necesario: ningún worker vivo del grupo lo tiene activo") : null,
        element("p", {class: "muted"}, entry.text),
        element("button", {class: mine ? "secondary" : "primary", onclick: () => act(() =>
            api(`/api/roles/${worker.worker_id}`, {method: "PUT", body: {roles: toggled(worker, entry.role)}}))}, mine ? "Soltar el rol" : "Asumir el rol"));
}

export async function rolesSection(act) {
    let view;
    try {
        view = await api("/api/roles");
    } catch (failure) {
        return element("section", {class: "panel"}, element("p", {class: "step"}, "Paso 3 de 3"), element("h1", {}, "Roles"),
            element("p", {class: "muted"}, "Todavía no se puede leer el estado del clúster: " + failure.message));
    }
    const cluster = view.cluster;
    const workers = cluster.workers.filter(worker => worker.node === view.node);
    return element("section", {class: "panel"},
        element("p", {class: "step"}, "Paso 3 de 3"),
        element("h1", {}, "Roles de este equipo"),
        element("p", {class: "muted"}, `Diseño ${cluster.design} · líder ${cluster.leader || "ninguno"} · primario de MongoDB ${cluster.primary || "ninguno"}`),
        workers.length === 0 ? element("p", {class: "muted"}, "El worker de este equipo aún no se ha registrado.") : null,
        workers.map(worker => element("div", {},
            element("h2", {}, worker.worker_id + (worker.alive ? "" : " · sin latido")),
            element("ul", {class: "seats"}, ROLES.map(entry => roleCard(worker, entry, cluster.needed, act))))));
}

export function operatorSection() {
    return element("section", {class: "panel"},
        element("p", {class: "step"}, "Paso 3 de 3"),
        element("h1", {}, "Operaciones del operador"),
        element("p", {class: "muted"}, "Este equipo no ejecuta nada que se mida: lanza los benchmarks del grupo y consulta la biblioteca."),
        element("div", {class: "actions"},
            element("a", {class: "button", href: "#benchmark"}, "Benchmark"),
            element("a", {class: "button", href: "#biblioteca"}, "Biblioteca")));
}
