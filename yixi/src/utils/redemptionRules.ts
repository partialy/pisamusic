/** Inert template only: never mount remote markup or retain URLs/attributes. */
export function redemptionRuleLines(html: string): string[] {
  const template = document.createElement("template");
  template.innerHTML = html.slice(0, 100_000);
  const parts: string[] = [];
  const blocked = new Set(["SCRIPT", "STYLE", "IFRAME", "OBJECT", "EMBED", "SVG", "MATH", "TEMPLATE", "NOSCRIPT"]);
  const blocks = new Set(["P", "DIV", "LI", "H1", "H2", "H3", "H4", "H5", "H6", "SECTION", "BLOCKQUOTE"]);
  function visit(node: Node) {
    if (node.nodeType === 3) { parts.push(node.textContent ?? ""); return; }
    const tag = node.nodeName;
    if (blocked.has(tag)) return;
    if (blocks.has(tag) || tag === "BR") parts.push("\n");
    if (tag === "LI") parts.push("• ");
    for (const child of Array.from(node.childNodes)) visit(child);
    if (blocks.has(tag)) parts.push("\n");
  }
  visit(template.content);
  return parts.join("").split(/\n+/).map(line => line.trim()).filter(Boolean);
}
