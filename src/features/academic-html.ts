import type { Element, Node } from 'parse5'

export function attr(element: Element, name: string) {
  return element.attrs.find(attribute => attribute.name === name)?.value ?? ''
}

export function hasClass(element: Element, className: string) {
  return attr(element, 'class').split(/\s+/).includes(className)
}

export function children(node: Node): Node[] {
  return 'childNodes' in node ? node.childNodes : []
}

export function collect(node: Node, matches: (element: Element) => boolean): Element[] {
  const found: Element[] = []
  for (const child of children(node)) {
    if ('tagName' in child && matches(child)) found.push(child)
    found.push(...collect(child, matches))
  }
  return found
}

export function textParts(node: Node): string[] {
  if ('value' in node) return [node.value]
  if ('tagName' in node && /^(script|style)$/.test(node.tagName)) return []
  return children(node).flatMap(textParts)
}

export function plainText(node: Node) {
  return textParts(node).join(' ')
}

export function clean(value: string) {
  return value.replace(/\s+/g, ' ').trim()
}

export function rowCells(row: Element) {
  return children(row).filter((cell): cell is Element => 'tagName' in cell && /^(td|th)$/.test(cell.tagName))
}

export function tableRows(table: Element) {
  return collect(table, node => node.tagName === 'tr' && (
    node.parentNode === table || ['thead', 'tbody', 'tfoot'].includes(node.parentNode?.nodeName ?? '')
      && !!node.parentNode && 'parentNode' in node.parentNode && node.parentNode.parentNode === table
  ))
}
