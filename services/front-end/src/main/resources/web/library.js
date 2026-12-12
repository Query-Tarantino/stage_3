import {api, element} from "./dom.js";

const PAGE = 20;
const STATUS_LABELS = {DOWNLOADED: "Descargado", INDEXING: "Descargado", PUBLISHED: "Publicado en el índice"};
const FILTERS = [["", "Todos"], ["PUBLISHED", "Publicados"], ["DOWNLOADED", "Descargados"], ["INDEXING", "Indexándose"]];
const SIZES = [14, 16, 18, 20, 22, 24, 28];
const preferences = {
    size: Number(localStorage.getItem("reader-size")) || 18,
    theme: localStorage.getItem("reader-theme") || "light"
};

function bookRow(book) {
    return element("li", {class: "book"},
        element("div", {},
            element("strong", {}, book.title || "Sin título"),
            element("span", {class: "muted"}, " · " + (book.author || "Autor desconocido")),
            element("p", {class: "muted"}, `#${book.book_id} · ${STATUS_LABELS[book.status]}${book.language ? " · " + book.language : ""}`)),
        element("a", {class: "button", href: `#biblioteca/${book.book_id}`}, "Leer"));
}

export async function renderCatalog(view, offset = 0, status = "") {
    const filter = element("select", {"aria-label": "Estado", onchange: () => renderCatalog(view, 0, filter.value)},
        FILTERS.map(([value, label]) => element("option", {value, selected: value === status}, label)));
    view.replaceChildren(element("section", {class: "panel"}, element("h1", {}, "Biblioteca"), element("p", {class: "muted"}, "Cargando el catálogo…")));
    let page;
    try {
        page = await api(`/api/library/books?offset=${offset}&limit=${PAGE}${status ? "&status=" + status : ""}`);
    } catch (failure) {
        view.replaceChildren(element("section", {class: "panel"}, element("h1", {}, "Biblioteca"),
            element("p", {}, "No se puede leer el catálogo del grupo: " + failure.message),
            element("button", {onclick: () => renderCatalog(view, offset, status)}, "Reintentar")));
        return;
    }
    const last = Math.min(page.offset + page.books.length, page.total);
    view.replaceChildren(element("section", {class: "panel"},
        element("header", {class: "catalog-head"}, element("h1", {}, "Biblioteca"), filter),
        element("p", {class: "muted"}, page.total ? `${page.offset + 1}–${last} de ${page.total} libros descargados` : "Todavía no hay libros descargados."),
        element("ul", {class: "books"}, page.books.map(bookRow)),
        element("div", {class: "actions"},
            element("button", {disabled: offset === 0, onclick: () => renderCatalog(view, Math.max(0, offset - PAGE), status)}, "Anteriores"),
            element("button", {disabled: last >= page.total, onclick: () => renderCatalog(view, offset + PAGE, status)}, "Siguientes"))));
}

function applyPreferences(reader) {
    reader.style.fontSize = preferences.size + "px";
    reader.dataset.theme = preferences.theme;
    localStorage.setItem("reader-size", preferences.size);
    localStorage.setItem("reader-theme", preferences.theme);
}

function resize(reader, step) {
    const index = SIZES.indexOf(preferences.size);
    preferences.size = SIZES[Math.min(SIZES.length - 1, Math.max(0, (index < 0 ? 2 : index) + step))];
    applyPreferences(reader);
}

export async function renderReader(view, bookId) {
    const back = element("a", {class: "button", href: "#biblioteca"}, "Volver al catálogo");
    view.replaceChildren(element("section", {class: "panel"}, back, element("p", {class: "muted"}, "Leyendo las copias del grupo…")));
    let book;
    try {
        book = await api(`/api/library/books/${bookId}`);
    } catch (failure) {
        view.replaceChildren(element("section", {class: "panel"}, back,
            element("h1", {}, "No se puede leer este libro"),
            element("p", {}, failure.status === 404 ? "Este libro no está descargado." : failure.message),
            failure.status === 404 ? null : element("button", {class: "primary", onclick: () => renderReader(view, bookId)}, "Reintentar")));
        return;
    }
    const text = element("div", {class: "reader-text"});
    text.textContent = book.body;
    const reader = element("article", {class: "reader"},
        element("header", {},
            element("h1", {}, book.title || "Sin título"),
            element("p", {class: "byline"}, book.author || "Autor desconocido"),
            element("p", {class: "muted small"}, `${book.published ? "Publicado en el índice" : "Descargado"} · copia de ${book.node}`)),
        text);
    const tools = element("div", {class: "reader-tools"}, back,
        element("button", {"aria-label": "Letra más pequeña", onclick: () => resize(reader, -1)}, "A−"),
        element("button", {"aria-label": "Letra más grande", onclick: () => resize(reader, 1)}, "A+"),
        element("button", {onclick: () => {
                preferences.theme = preferences.theme === "light" ? "dark" : "light";
                applyPreferences(reader);
            }}, "Claro / oscuro"));
    applyPreferences(reader);
    view.replaceChildren(tools, reader);
    scrollTo(0, 0);
}
