import type { Rule, Scope } from '../../types/system/role'

export function scoped(code: string): Rule {
  return { permissionCode: code, scopeType: 'ALL', scopeTarget: '' }
}

export function scopeText(scope: Scope) {
  return scope.scopeType + (scope.scopeTarget ? ' / ' + scope.scopeTarget : '')
}

export function difference(previous:string[],current:string[]) {
  const added=current.filter(k=>!previous.includes(k))
  const removed=previous.filter(k=>!current.includes(k))
  return [added.length?'新增　'+added.join('、'):'',removed.length?'移除　'+removed.join('、'):''].filter(Boolean).join('\n')||'无变化'
}
