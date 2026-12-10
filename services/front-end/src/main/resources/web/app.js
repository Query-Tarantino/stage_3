"use strict";
const view = document.querySelector("#view"),
  notice = document.querySelector("#notice");
let state,
  revision = 0;
const page = () => location.hash.slice(1) || "setup";
const titles = {
  setup: "Configuración",
  roles: "Clúster y roles",
  benchmark: "Benchmark",
  library: "Biblioteca",
};
function el(tag, text, cls) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (cls) node.className = cls;
  return node;
}
function add(parent, ...nodes) {
  parent.append(...nodes);
  return parent;
}
function box(parent, title) {
  const card = el("section", undefined, "panel");
  parent.append(card);
  if (title) card.append(el("h2", title));
  return card;
}
function message(text) {
  notice.textContent = text || "";
  notice.hidden = !text;
}
async function api(path, body) {
  const options =
    body === undefined
      ? {}
      : {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(body),
        };
  const response = await fetch("/api" + path, options);
  const value = await response.json();
  if (!response.ok) throw Error(value.error);
  return value;
}
function button(text, action, secondary = false) {
  const b = el("button", text, secondary ? "secondary" : "");
  b.onclick = async () => {
    b.disabled = true;
    message("");
    try {
      await action();
    } catch (e) {
      message(e.message);
    } finally {
      b.disabled = false;
    }
  };
  return b;
}
function select(items) {
  const s = el("select");
  for (const item of items) s.add(new Option(item, item));
  return s;
}
function label(text, node) {
  return add(el("label"), el("span", text + " "), node);
}
function go(hash) {
  location.hash = hash;
}
const seatNames = {
  operator: "Operador",
  n1: "n1",
  n2: "n2",
  n3: "n3",
  n4: "n4",
};
const seats = {
  operator: "Administra la sesión, ejecuta la carga y guarda los resultados.",
  n1: "Worker, control, MongoDB, Consul y gateway.",
  n2: "Worker, control, MongoDB, Consul y gateway.",
  n3: "Worker, control, MongoDB y Consul.",
  n4: "Worker y cliente Consul.",
};
const roles = {
  crawler: [
    "Crawler · Explorador",
    "Descarga libros y guarda sus copias. Sin un crawler activo, dejan de entrar libros nuevos.",
  ],
  indexer: [
    "Indexer · Archivista",
    "Publica el índice. Sin un indexer activo, los libros nuevos quedan pendientes de aparecer en las búsquedas.",
  ],
  query: [
    "Query · Bibliotecario",
    "Atiende búsquedas. El gateway necesita al menos una instancia preparada para servirlas.",
  ],
};
const me = () => state.group?.members.find((m) => m.id === state.machine);
function members(card, g) {
  const list = el("ul");
  for (const m of g.members)
    list.append(
      el(
        "li",
        m.name +
          " · " +
          (seatNames[m.seat] || "Puesto pendiente") +
          (m.roles.length ? " · asignados: " + m.roles.join(", ") : ""),
      ),
    );
  add(card, el("p", g.members.length + " de 5 equipos"), list);
}
function join(card, prefill = "") {
  const input = el("input");
  input.placeholder = "Dirección IPv4 o invitación completa";
  input.value = prefill;
  add(
    card,
    label("Invitación del grupo", input),
    button("Unirme", async () => {
      await api("/join", { code: input.value });
      await render();
    }),
  );
}
function setup() {
  view.append(el("p", state.prerequisites, "muted"));
  if (!state.configured) {
    const c = box(view, "Alta del equipo");
    c.append(
      button("Configurar este equipo", async () => {
        await api("/configure", {});
        await render();
      }),
    );
    return;
  }
  if (!state.group) {
    const c = box(
      view,
      state.nearby.length ? "Grupos en la red" : "No hay grupos disponibles",
    );
    for (const e of state.nearby) {
      const slot = box(c, "Clúster " + e.group.label);
      members(slot, e.group);
      if (e.group.members.length < 5 && e.enrollment) slot.append(button("Unirme", async () => {
        await api("/join",{code:e.address.host+":"+e.address.port+"/"+e.group.id+"/"+e.enrollment});
        await render();
      }));
    }
    const available=["A","B"].filter(name=>!state.nearby.some(e=>e.group.label===name));
    const chooser = select(available);
    if (available.length) add(
      c,
      label("Nombre del grupo", chooser),
      button(
        state.nearby.length ? "Crear otro grupo" : "Crear un grupo",
        async () => {
          await api("/create", { label: chooser.value });
          await render();
        },
      ),
    );
    join(box(view, "Unión por dirección o código"));
    return;
  }
  const c = box(view, "Clúster " + state.group.label);
  members(c, state.group);
  if (state.invitation) {
    c.append(
      el(
        "p",
        "Comparte esta invitación con los otros cuatro equipos.",
        "muted",
      ),
      el("code", state.invitation),
    );
  }
  if (!me()?.seat) {
    const grid = el("div", undefined, "grid");
    view.append(grid);
    for (const [id, desc] of Object.entries(seats)) {
      const card = box(grid, seatNames[id]);
      const holder = state.group.members.find((m) => m.seat === id);
      card.append(
        el("p", desc),
        el("p", holder ? "Ocupado por " + holder.name : "Disponible"),
      );
      if (!holder)
        card.append(
          button("Elegir " + seatNames[id], async () => {
            try {
              await api("/seat", { seat: id });
            } catch (e) {
              await render();
              throw e;
            }
            go("roles");
          }),
        );
    }
  } else c.append(button("Ver mi puesto", () => go("roles"), true));
}
async function roleView(version) {
  const m = me();
  if (!m?.seat) {
    view.append(button("Elegir grupo y puesto", () => go("setup")));
    return;
  }
  const c = box(view, "Mi puesto · " + seatNames[m.seat]);
  c.append(el("p", seats[m.seat]), el("p", state.installation, "muted"));
  const form = el("div");
  const live = box(view, "Workers del grupo");
  c.append(form);
  let workers = [];
  try {
    workers = (await api("/workers")).workers;
  } catch (e) {
    live.append(el("p", e.message + " · Pendiente de conexión."));
  }
  if (version !== revision) return;
  for (const w of workers)
    live.append(
      el(
        "p",
        w.worker_id +
          " · asignados: " +
          w.roles_assigned.join(", ") +
          " · activos: " +
          w.roles_active.join(", "),
      ),
    );
  if (m.seat === "operator") return;
  const inputs = [];
  for (const [id, [name, description]] of Object.entries(roles)) {
    const check = el("input");
    check.type = "checkbox";
    check.checked = m.roles.includes(id);
    check.value = id;
    inputs.push(check);
    const row = el("label", undefined, "role");
    add(
      row,
      check,
      el("strong", name),
      el("small", description),
      el(
        "small",
        workers.length
          ? workers.some((w) => w.alive && w.roles_active.includes(id))
            ? "Activo en el grupo"
            : "El grupo necesita este rol"
          : "Esperando al registro de workers",
      ),
    );
    form.append(row);
  }
  form.append(
    button("Guardar roles", async () => {
      await api("/roles", {
        roles: inputs.filter((i) => i.checked).map((i) => i.value),
      });
      await render();
    }),
  );
}
const packs = {
  "design-comparison":
    "local y grid en W1–W4, tres repeticiones; 8 y 32 clientes, 10 s de calentamiento y 30 s de medida.",
  comparison: "Comparación distribuida y coste de backups de grid.",
  behaviour: "Frescura del índice, enrutamiento, rotación y cliente del curso.",
  faults: "Fallos controlados F1, F2 y pérdida de mayoría.",
  six: "Requiere seis nodos y un operador.",
  "local-comparison": "Ambos diseños con P1–P4 en un solo ordenador.",
};
function benchmarks() {
  const cards = el("div", undefined, "grid");
  view.append(cards);
  for (const target of ["A", "B"]) {
    const c = box(cards, "Clúster " + target),
      s = select(state.packs),
      desc = el("p"),
      design = select(["Ambos", "local", "grid"]),
      jar = el("input"),
      filter = el("input"),
      preview = el("pre");
    const localOperator =
      state.group?.label === target && me()?.seat === "operator";
    if (localOperator) {
      const share = el("details");
      add(
        share,
        el("summary", "Vincular otra consola de benchmark"),
        el("code", state.operator_code),
      );
      c.append(share);
    } else if (!state.paired.includes(target)) {
      const code = el("input");
      code.type = "password";
      add(
        c,
        label("Código del operador del clúster " + target, code),
        button(
          "Vincular operador",
          async () => {
            await api("/pair", { target, code: code.value });
            await render();
          },
          true,
        ),
      );
    }
    jar.placeholder = "Ruta a load-test.jar";
    filter.placeholder = "p. ej. routing-trace";
    const d = label("Diseño", design),
      j = label("JAR del curso", jar),
      f = label("Experimentos (opcional)", filter);
    let approved = "";
    function selection() {
      return {
        pack: s.value,
        design: d.hidden || design.value === "Ambos" ? null : design.value,
        scripts: f.hidden
          ? []
          : filter.value
              .split(",")
              .map((x) => x.trim())
              .filter(Boolean),
      };
    }
    function update() {
      desc.textContent = packs[s.value];
      d.hidden = !["behaviour", "faults", "six"].includes(s.value);
      f.hidden = !["comparison", "behaviour"].includes(s.value);
      const scripts = selection().scripts;
      j.hidden =
        s.value !== "behaviour" ||
        (scripts.length > 0 && !scripts.includes("course-client"));
      approved = "";
      preview.textContent = "";
      localStorage.setItem("pack" + target, s.value);
    }
    s.value = localStorage.getItem("pack" + target) || state.packs[0];
    s.onchange = update;
    design.onchange = update;
    filter.oninput = update;
    update();
    add(
      c,
      label("Pack", s),
      desc,
      d,
      f,
      j,
      el("p", "Resultados en benchmarks/runs/", "muted"),
      button(
        "Ver plan",
        async () => {
          const req = { target, selection: selection() };
          const p = await api("/preview", req);
          preview.textContent =
            "Operador: " +
            (p.cluster.members.find((x) => x.seat === "operator")?.name ||
              "pendiente") +
            "\nNodos: " +
            p.cluster.members.map((x) => x.seat || "pendiente").join(", ") +
            "\n" +
            p.steps.join("\n");
          approved = JSON.stringify(req);
        },
        true,
      ),
      preview,
      button("Arrancar benchmark clúster " + target, async () => {
        const req = { target, selection: selection() };
        if (approved !== JSON.stringify(req))
          throw Error("Revisa el plan de este clúster antes de arrancar.");
        await api("/start", { ...req, jar: jar.value });
        await render();
      }),
    );
  }
  const history = box(view, "Ejecuciones");
  const version = revision;
  for (const target of ["A", "B"]) {
    const slot = box(history, "Clúster " + target);
    if (
      !(
        state.paired.includes(target) ||
        (state.group?.label === target && me()?.seat === "operator")
      )
    ) {
      slot.append(el("p", "Operador pendiente de vincular."));
      continue;
    }
    const records = el("div");
    slot.append(records);
    const refresh = async () => {
      if (revision !== version) return;
      try {
        const jobs = await api("/history?" + target);
        if (revision !== version) return;
        const items = el("div");
        for (const job of jobs) {
          const c = box(items, job.selection.pack);
          add(
            c,
            el("p", job.status + " · " + job.message),
            el("code", job.runs.join(" · ")),
            button(
              "Ver log",
              async () => {
                const log = await api("/log?" + target + "/" + job.id);
                const dialog = el("dialog");
                add(
                  dialog,
                  el("pre", log.text),
                  button("Cerrar", () => dialog.close(), true),
                );
                dialog.onclose = () => dialog.remove();
                document.body.append(dialog);
                dialog.showModal();
              },
              true,
            ),
          );
        }
        if (!jobs.length) items.append(el("p", "Aún no hay ejecuciones."));
        records.replaceChildren(items);
      } catch (e) {
        records.textContent = e.message;
      }
      if (revision === version) setTimeout(refresh, 4000);
    };
    refresh();
  }
}
async function library(version) {
  if (!state.group) {
    view.append(el("p", "Únete a un grupo para consultar sus libros."));
    return;
  }
  const parts = page().split("/");
  if (parts[0] === "book") {
    const data = await api("/book?" + Number(parts[1]));
    if (version !== revision) return;
    const book = data.book;
    const c = el("article", undefined, "reader");
    const body = el("div", data.body, "prose");
    let size = Number(localStorage.getItem("reader-size") || 1);
    function resize(delta) {
      size = Math.max(0, Math.min(3, size + delta));
      body.className = "prose size" + size;
      localStorage.setItem("reader-size", size);
    }
    resize(0);
    add(
      view,
      add(
        el("div", undefined, "row"),
        button("Volver al catálogo", () => go("library"), true),
        button("A−", () => resize(-1), true),
        button("A+", () => resize(1), true),
        button(
          "Tema claro / oscuro",
          () => {
            document.body.classList.toggle("dark");
            localStorage.setItem(
              "reader-dark",
              document.body.classList.contains("dark"),
            );
          },
          true,
        ),
      ),
      c,
    );
    add(
      c,
      el("h1", book.title || "Libro " + book.id),
      el(
        "p",
        [book.author, ...book.languages].filter(Boolean).join(" · "),
        "muted",
      ),
      body,
    );
    return;
  }
  const after = Number(parts[1] || 0);
  const books = await api("/library?" + after);
  if (version !== revision) return;
  const grid = el("div", undefined, "grid");
  view.append(grid);
  for (const book of books) {
    const c = box(grid, book.title || "Libro " + book.id);
    add(
      c,
      el(
        "p",
        [book.author, ...book.languages].filter(Boolean).join(" · ") ||
          "Metadatos pendientes",
        "muted",
      ),
      el(
        "p",
        book.status === "PUBLISHED"
          ? "Publicado"
          : "Descargado · " + book.status,
      ),
      button("Leer", () => go("book/" + book.id)),
    );
  }
  if (!books.length) view.append(el("p", "No hay más libros descargados."));
  if (after)
    view.append(button("Inicio del catálogo", () => go("library"), true));
  if (books.length === 20)
    view.append(
      button("Siguiente página", () => go("library/" + books.at(-1).id), true),
    );
}
async function render() {
  const version = ++revision;
  message("");
  try {
    const next = await api("/state");
    if (version !== revision) return;
    state = next;
    view.replaceChildren();
    let key = page().split("/")[0];
    if (key === "book") key = "library";
    if (!titles[key]) key = "setup";
    document.querySelectorAll("nav a").forEach((a) => {
      if (a.hash === "#" + key) a.setAttribute("aria-current", "page");
      else a.removeAttribute("aria-current");
    });
    if (!page().startsWith("book/")) view.append(el("h1", titles[key]));
    if (key === "setup") setup();
    if (key === "roles") await roleView(version);
    if (key === "benchmark") benchmarks();
    if (key === "library") await library(version);
  } catch (e) {
    if (version === revision) {
      message(e.message);
      view.append(button("Reintentar", render, true));
    }
  }
}
document.body.classList.toggle(
  "dark",
  localStorage.getItem("reader-dark") === "true",
);
addEventListener("hashchange", render);
render();
