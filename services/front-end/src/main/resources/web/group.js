import {api, element} from "./dom.js";
import {operatorSection, rolesSection} from "./roles.js";

const REFRESH_MS = 2000;
const CAPACITY = 5;
const SEATS = ["OPERATOR", "N1", "N2", "N3", "N4"];
const QUORUM = ["N1", "N2", "N3"];
const SEAT_LABELS = {OPERATOR: "Operador", N1: "n1", N2: "n2", N3: "n3", N4: "n4"};
const PROCESSES = {
    OPERATOR: ["operaciones", "bench", "checks", "generador de carga"],
    N1: ["worker", "control", "mongo", "Consul servidor", "gateway"],
    N2: ["worker", "control", "mongo", "Consul servidor", "gateway"],
    N3: ["worker", "control", "mongo", "Consul servidor"],
    N4: ["worker", "Consul cliente"]
};
const ROLE_LABELS = {crawler: "Explorador", indexer: "Archivista", query: "Bibliotecario"};
const LOG_LINES = 14;
const SEAT_STATES = {
    PREPARING: "Preparando el puesto: imágenes, corpus y procesos…",
    STOPPED: "Puesto guardado · servicios detenidos",
    RUNNING: "En marcha",
    FAILED: "No se pudo arrancar el puesto. Revisa el registro y pulsa Reintentar."
};

const holder = (group, seat) => group.members.find(member => member.seat === seat);

function seatOccupation(group, seat) {
    const member = holder(group, seat);
    if (!member) return {label: "libre", tone: "free"};
    return member.seat_state === "RUNNING" ? {label: "ocupado", tone: "taken"} : {label: "pendiente", tone: "pending"};
}

function memberLine(member) {
    const roles = member.roles.map(role => ROLE_LABELS[role] || role).join(", ");
    return element("li", {},
        element("strong", {}, member.hostname),
        " · ", member.seat ? SEAT_LABELS[member.seat] : "Puesto pendiente",
        roles ? element("span", {class: "muted"}, " · " + roles) : null);
}

function groupCard(group, actions) {
    return element("article", {class: "group-card"},
        element("header", {},
            element("h2", {}, "Grupo " + group.name),
            element("span", {class: "count"}, `${group.members.length} de ${CAPACITY} equipos`)),
        element("ul", {class: "members"}, group.members.map(memberLine)),
        actions);
}

function problemText(failure) {
    if (failure.body && failure.body.code === "SEAT_TAKEN") return "Otro equipo se ha llevado ese puesto justo antes. Elige otro.";
    if (failure.status === 503) return "El equipo que guarda el grupo no responde. Comprueba que sigue encendido y en la misma red.";
    return failure.message;
}

function stepOne(state, act) {
    const groups = state.groups.filter(group => !state.group || group.group_id !== state.group.group_id);
    const create = state.name_for_new_group
        ? element("button", {class: groups.length ? "secondary" : "primary", onclick: () => act(() => api("/api/group", {method: "POST"}))},
            groups.length ? "Crear otro grupo" : "Crear un grupo")
        : null;
    return element("section", {class: "panel"},
        element("p", {class: "step"}, "Paso 1 de 3"),
        element("h1", {}, "Elige un grupo"),
        groups.length === 0 ? element("p", {class: "muted"}, "No hay grupos disponibles en esta red.") : null,
        element("div", {class: "cards"}, groups.map(group => groupCard(group,
            group.members.length < CAPACITY
                ? element("button", {class: "primary", onclick: () => act(() => api("/api/group/join", {method: "POST", body: {code: group.registry}}))}, "Unirme")
                : element("p", {class: "muted"}, "Completo")))),
        element("div", {class: "actions"}, create));
}

function seatTile(state, seat, act) {
    const occupation = seatOccupation(state.group, seat);
    const member = holder(state.group, seat);
    const mine = member && member.machine_id === state.machine_id;
    return element("li", {class: `seat ${occupation.tone}${mine ? " mine" : ""}`},
        element("header", {},
            element("strong", {}, SEAT_LABELS[seat]),
            element("span", {class: "badge"}, mine ? "tu puesto" : occupation.label)),
        element("p", {class: "muted"}, PROCESSES[seat].join(" · ")),
        member ? element("p", {}, member.hostname) : null,
        !member && !state.mySeat ? element("button", {class: "primary", onclick: () => act(() => api("/api/group/seat", {method: "PUT", body: {seat}}))}, "Elegir") : null);
}

function seatStatus(state, missing, act) {
    if (!state.mySeat || state.mySeat === "OPERATOR") return null;
    const seatState = state.me.seat_state;
    const text = seatState === "WAITING_QUORUM" || (seatState === "PREPARING" && missing.length)
        ? `Puesto guardado · esperando a ${missing.join(", ")} para completar el quórum`
        : SEAT_STATES[seatState] || "";
    return element("div", {class: "notice " + seatState.toLowerCase()},
        element("p", {}, text),
        seatState === "FAILED" ? element("button", {class: "primary", onclick: () => act(() => api("/api/group/seat/retry", {method: "POST"}))}, "Reintentar") : null,
        state.log ? element("pre", {class: "log"}, state.log) : null);
}

function stepTwo(state, act) {
    const missing = QUORUM.filter(seat => !holder(state.group, seat)).map(seat => SEAT_LABELS[seat]);
    const waiting = seatStatus(state, missing, act);
    return element("section", {class: "panel"},
        element("p", {class: "step"}, state.mySeat ? "Paso 2 de 3 · puesto elegido" : "Paso 2 de 3"),
        element("h1", {}, state.mySeat ? "Tu puesto: " + SEAT_LABELS[state.mySeat] : "Elige tu puesto en el grupo " + state.group.name),
        element("p", {class: "muted"}, "Código para unirse: ", element("code", {}, state.code)),
        waiting,
        missing.length && (!state.mySeat || state.mySeat === "OPERATOR") ? element("p", {class: "muted"}, "Le falta al grupo para arrancar: " + missing.join(", ")) : null,
        element("ul", {class: "seats"}, SEATS.map(seat => seatTile(state, seat, act))),
        state.mySeat ? element("div", {class: "actions"},
            element("button", {class: "secondary", onclick: () => act(() => api("/api/group/seat", {method: "DELETE"}))}, "Dejar el puesto"),
            state.mySeat !== "OPERATOR" ? element("span", {class: "muted"}, "Para los procesos de este equipo y borra sus datos; el corpus se queda.") : null) : null,
        groupCard(state.group, null));
}

function joinByCode(act) {
    const input = element("input", {id: "join-code", placeholder: "192.168.1.20:7071/…", autocomplete: "off", spellcheck: "false"});
    return element("form", {class: "panel join", onsubmit: event => {
            event.preventDefault();
            act(() => api("/api/group/join", {method: "POST", body: {code: input.value}}));
        }},
        element("label", {for: "join-code"}, "¿No ves tu grupo? Únete con su código o con la dirección del equipo que lo creó"),
        element("div", {class: "inline"}, input, element("button", {type: "submit"}, "Unirme")));
}

async function tail(jobId) {
    const text = await api(`/api/jobs/${jobId}/log?from=0`).catch(() => "");
    return String(text).trimEnd().split("\n").slice(-LOG_LINES).join("\n");
}

export function renderGroup(view) {
    const live = element("div", {class: "stack"});
    const message = element("p", {class: "error", role: "alert"});
    const extra = element("div");
    view.replaceChildren(message, live, extra);
    let showingJoin = false;

    async function act(change) {
        message.textContent = "";
        try {
            await change();
        } catch (failure) {
            message.textContent = problemText(failure);
        }
        await refresh();
    }

    async function refresh() {
        let state;
        try {
            state = await api("/api/group");
        } catch (failure) {
            message.textContent = problemText(failure);
            return;
        }
        const mine = state.group && state.group.members.find(member => member.machine_id === state.machine_id);
        state.me = mine;
        state.mySeat = mine ? mine.seat : null;
        state.log = state.seat_job ? await tail(state.seat_job.job_id) : "";
        const third = !state.me ? null
            : state.mySeat === "OPERATOR" ? operatorSection()
            : state.me.seat_state === "RUNNING" ? await rolesSection(act) : null;
        live.replaceChildren(state.group ? stepTwo(state, act) : stepOne(state, act), ...(third ? [third] : []));
        if (!state.group && !showingJoin) {
            extra.replaceChildren(joinByCode(act));
            showingJoin = true;
        } else if (state.group) {
            extra.replaceChildren();
            showingJoin = false;
        }
    }

    refresh();
    const timer = setInterval(refresh, REFRESH_MS);
    return () => clearInterval(timer);
}
