import type { Node } from '../../types/system/menu'

export function flatten(nodes: Node[]): Node[] {
  return nodes.flatMap(node => [node, ...flatten(node.children)])
}
