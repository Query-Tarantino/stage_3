import {api, element} from "./dom.js";

const REFRESH_MS = 3000;
const LOG_LINES = 40;
const LOCAL_COMPARISON = "integration-test.local-comparison";
const DESIGN_CHOICE = {
    "design-comparison": "both",
    "comparison": "both",
    "behaviour": "one-or-both",
    "faults": "one-or-both",
    "e2e": "one",
    "six": "one-or-both"
};
const STATUS = {RUNNING: "en curso", SUCCEEDED: "terminado", FAILED: "con errores"};

function chosenArguments(pack, design) {
    const choice = DESIGN_CHOICE[pack];
    if (choice === "one") return [design || "local"];
    if (choice === "one-or-both" && design) return ["--design", design];
    return [];
}

function designSelect(pack) {
    const choice = DESIGN_CHOICE[pack];
    if (choice === "both") return element("span", {class: "muted"}, "Ambos diseños");
    const options = choice === "one" ? [] : [element("option", {value: ""}, "Ambos diseños")];
    return element("select", {"aria-label": "Diseño"}, options, ["local", "grid"].map(design => element("option", {value: design}, design)));
}

function planView(plan) {
    return element("div", {class: "notice"},
        element("p", {}, `Grupo ${plan.group_id} · máquina operadora ${plan.operator} · pack ${plan.pack}`),
        element("p", {}, `Diseños ${plan.designs.join(", ")} · nodos ${plan.nodes.join(", ")}`),
        element("pre", {class: "log"}, plan.steps.join("\n")));
}

async function runLinks(groupId, runIds) {
    const runs = await Promise.all(runIds.map(async runId => {
        const files = await api(`/api/benchmarks/${groupId}/runs/${encodeURIComponent(runId)}/files`).catch(() => []);
        return element("li", {}, element("strong", {}, runId), element("ul", {class: "small"}, files.map(file =>
            element("li", {}, element("a", {href: `/api/benchmarks/${groupId}/runs/${encodeURIComponent(runId)}/files/${file.path}`, target: "_blank"},
                file.path), ` · ${file.size} B`))));
    }));
    return runs.length ? element("ul", {class: "members"}, runs) : null;
}

async function progressView(group) {
    if (!group.job) return element("p", {class: "muted"}, "Este grupo todavía no ha arrancado ningún benchmark.");
    const job = group.job;
    const log = await api(`/api/benchmarks/${group.group_id}/jobs/${job.job_id}/log?from=0`).catch(() => "");
    return element("div", {class: "notice " + (job.status === "RUNNING" ? "running" : job.status === "SUCCEEDED" ? "" : "failed")},
        element("p", {}, `${job.operation} ${job.arguments.join(" ")} · ${STATUS[job.status] || job.status}`
            + (job.exit_code === null || job.exit_code === undefined ? "" : ` · código ${job.exit_code}`)),
        element("pre", {class: "log"}, String(log).trimEnd().split("\n").slice(-LOG_LINES).join("\n")),
        await runLinks(group.group_id, group.run_ids || []));
}

function groupCard(group) {
    const message = element("p", {class: "error", role: "alert"});
    const plan = element("div");
    const progress = element("div");
    const packs = element("select", {"aria-label": "Pack"}, group.packs.map(pack => element("option", {value: pack}, pack)));
    const designHolder = element("span", {}, designSelect(packs.value));
    packs.addEventListener("change", () => {
        designHolder.replaceChildren(designSelect(packs.value));
        plan.replaceChildren();
    });

    async function send(dryRun) {
        message.textContent = "";
        const select = designHolder.querySelector("select");
        const body = {pack: packs.value, arguments: chosenArguments(packs.value, select ? select.value : ""), dry_run: dryRun};
        try {
            const answer = await api(`/api/benchmarks/${group.group_id}`, {method: "POST", body});
            if (dryRun) plan.replaceChildren(planView(answer));
            else plan.replaceChildren();
        } catch (failure) {
            message.textContent = failure.message;
        }
    }

    const card = element("section", {class: "panel stack"},
        element("header", {class: "catalog-head"}, element("h2", {}, `Clúster ${group.name}`),
            element("span", {class: "muted"}, group.operator ? `Máquina operadora ${group.operator}` : "Sin máquina operadora")),
        message,
        element("div", {class: "inline"}, packs, designHolder,
            element("button", {type: "button", onclick: () => send(true), disabled: !group.operator}, "Ver qué hará"),
            element("button", {type: "button", class: "primary", onclick: () => send(false), disabled: !group.operator},
                `Arrancar benchmark clúster ${group.name}`)),
        plan, progress);
    return {card, progress};
}

function localComparison() {
    const message = element("p", {class: "muted"},
        "Compara los dos diseños en la pila de desarrollo de este ordenador, sin el laboratorio. Solo desde un clon del repositorio.");
    return element("section", {class: "panel"},
        element("h2", {}, "Este ordenador"),
        message,
        element("button", {type: "button", onclick: async () => {
                try {
                    const job = await api(`/api/operations/${LOCAL_COMPARISON}`, {method: "POST", body: {arguments: []}});
                    message.textContent = `Comparación arrancada: trabajo ${job.job_id}.`;
                } catch (failure) {
                    message.textContent = failure.message;
                }
            }}, "Comparar en este ordenador"));
}

export function renderBenchmark(view) {
    const cards = new Map();
    const groups = element("div", {class: "stack"});
    const notice = element("p", {class: "muted"});
    view.replaceChildren(element("h1", {}, "Benchmark"), notice, groups, localComparison());

    async function refresh() {
        let answer;
        try {
            answer = await api("/api/benchmarks");
        } catch (failure) {
            notice.textContent = "No se pudo leer los grupos: " + failure.message;
            return;
        }
        notice.textContent = answer.groups.length ? "" : "Ningún grupo visible en la red del laboratorio.";
        for (const group of answer.groups) {
            if (!cards.has(group.group_id)) {
                const built = groupCard(group);
                cards.set(group.group_id, built);
                groups.append(built.card);
            }
            cards.get(group.group_id).progress.replaceChildren(await progressView(group));
        }
    }
    refresh();
    const timer = setInterval(refresh, REFRESH_MS);
    return () => clearInterval(timer);
}
