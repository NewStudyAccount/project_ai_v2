import { api, queryString } from '../client'
import type { List, Result } from '../../types/common'
import type { AddMember, DirectoryUser, EffectivePermissions, Member, MemberBindings, MemberQuery, MemberStatus } from '../../types/system/member'

const path = '/members'

export function listMembers(query: MemberQuery) {
  return api<List<Member>>(path + '?' + queryString(query))
}

export function getMember(id: string) {
  return api<Member>(path + '/' + id)
}

export function listDirectoryUsers(cursor?: string) {
  return api<List<DirectoryUser>>('/directory?limit=50' + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''))
}

export function getEffectivePermissions(id: string) {
  return api<EffectivePermissions>(path + '/' + id + '/effective-permissions')
}

export function addMember(data: AddMember) {
  return api<Result>(path, 'POST', data)
}

export function updateMemberStatus(id: string, version: string, data: MemberStatus) {
  return api<Result>(path + '/' + id + '/status', 'PATCH', data, version)
}

export function updateMemberRoles(id: string, version: string, data: MemberBindings) {
  return api<Result>(path + '/' + id + '/roles', 'PUT', data, version)
}
