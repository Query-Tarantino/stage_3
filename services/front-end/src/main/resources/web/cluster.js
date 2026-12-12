import {api, element} from "./dom.js";

const REFRESH_MS = 2000;

function workerRow(worker) {
    return element("tr", {},
        element("td", {}, worker.worker_id),
        element("td", {}, worker.node),
        element("td", {}, worker.alive ? "vivo" : "sin latido"),
        element("td", {}, worker.roles_assigned.join(", ") || "—"),
        element("td", {}, worker.roles_active.join(", ") || "—"));
}

export function renderCluster(view) {
    async function refresh() {
        let roles;
        try {
            roles = (await api("/api/roles")).cluster;
        } catch (failure) {
            view.replaceChildren(element("section", {class: "panel"}, element("h1", {}, "Clúster y roles"),
                element("p", {class: "muted"}, "El clúster del grupo todavía no responde: " + failure.message)));
            return;
        }
        view.replaceChildren(element("section", {class: "panel"},
            element("h1", {}, "Clúster y roles"),
            element("p", {}, `Diseño ${roles.design} · líder ${roles.leader || "ninguno"} · primario de MongoDB ${roles.primary || "ninguno"}`),
            roles.needed.length ? element("p", {class: "needed"}, "Roles sin ningún worker activo: " + roles.needed.join(", ")) : null,
            element("table", {},
                element("thead", {}, element("tr", {}, ["Worker", "Nodo", "Estado", "Asignados", "Activos"].map(title => element("th", {}, title)))),
                element("tbody", {}, roles.workers.map(workerRow)))));
    }
    refresh();
    const timer = setInterval(refresh, REFRESH_MS);
    return () => clearInterval(timer);
}
