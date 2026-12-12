export function element(tag, attributes = {}, ...children) {
    const node = document.createElement(tag);
    for (const [name, value] of Object.entries(attributes)) {
        if (name === "class") node.className = value;
        else if (name.startsWith("on")) node.addEventListener(name.slice(2), value);
        else if (value !== false && value !== null && value !== undefined) node.setAttribute(name, value === true ? "" : value);
    }
    for (const child of children.flat()) {
        if (child !== null && child !== undefined && child !== false) node.append(child instanceof Node ? child : String(child));
    }
    return node;
}

export async function api(path, options = {}) {
    const response = await fetch(path, {
        ...options,
        headers: options.body ? {"Content-Type": "application/json"} : {},
        body: options.body ? JSON.stringify(options.body) : undefined
    });
    const type = response.headers.get("Content-Type") || "";
    const body = type.includes("json") ? await response.json() : await response.text();
    if (!response.ok) throw Object.assign(new Error(body.detail || body.title || response.statusText), {status: response.status, body});
    return body;
}
