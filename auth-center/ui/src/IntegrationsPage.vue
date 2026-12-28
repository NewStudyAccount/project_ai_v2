<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { api, message, type AdminUser, type Client, type Entry, type Page, type Site } from './api'
import { usePage } from './usePage'
import ConfirmAction from './ConfirmAction.vue'
import ListFooter from './ListFooter.vue'
import SideDrawer from './SideDrawer.vue'

const props = defineProps<{ clients: boolean }>()
const base = props.clients ? '/admin/clients' : '/admin/systems'
const filters = reactive({ q: '', status: 'ALL', purpose: 'ALL', systemId: '' })

function buildUrl() {
  const params = new URLSearchParams()
  if (filters.q.trim()) params.set('q', filters.q.trim())
  if (filters.status !== 'ALL') params.set('status', filters.status)
  if (props.clients && filters.purpose !== 'ALL') params.set('purpose', filters.purpose)
  if (props.clients && filters.systemId) params.set('systemId', filters.systemId)
  const qs = params.toString()
  return qs ? `${base}?${qs}` : base
}

const { rows, busy, error, success, cursor, next, load, page, change } = usePage<Client | Site>(buildUrl)
const sites = ref<Site[]>([])
const editing = ref<Site | Client | null>()
const drawerError = ref('')
const key = ref('')
const name = ref('')
const entry = ref('')
const siteId = ref('')
const purpose = ref<Client['purpose']>('SYSTEM_SPA')
const callbacks = ref('')
const directory = ref(false)
const secret = ref('')
const confirm = ref<InstanceType<typeof ConfirmAction>>()
const site = computed(() => sites.value.find(s => s.id === siteId.value))
const scopes = computed(() => ['openid', 'profile', (site.value?.systemKey || '系统标识') + '.api',
  ...(directory.value ? ['directory.read'] : [])])

async function loadSites() {
  let url = '/admin/systems?limit=100'
  const all: Site[] = []
  do {
    const result: Page<Site> = await api<Page<Site>>(url)
    all.push(...result.items)
    url = result.nextCursor ? '/admin/systems?limit=100&cursor=' + encodeURIComponent(result.nextCursor) : ''
  } while (url)
  sites.value = all
}

async function edit(row: Site | Client | null) {
  if (busy.value) return
  secret.value = drawerError.value = ''
  if (props.clients) {
    busy.value = true
    try { await loadSites() }
    catch (e) { error.value = message(e); return }
    finally { busy.value = false }
  }
  editing.value = row
  key.value = row ? ('clientId' in row ? row.clientId : row.systemKey) : ''
  name.value = row && 'name' in row ? row.name : ''
  entry.value = row && 'entryUrl' in row ? row.entryUrl : ''
  const app = row && 'clientId' in row ? row : undefined
  siteId.value = app?.systemId || ''
  purpose.value = app?.purpose || 'SYSTEM_SPA'
  callbacks.value = app?.redirectUris.join('\n') || ''
  directory.value = !!app && (app.directoryEnabled || app.scopes.includes('directory.read'))
}

function validCallback(value: string) {
  try {
    const url = new URL(value)
    return /^http:\/\/[^/?#*,@\\]+(?:\/.*)?$/.test(value) && value.length <= 512 && !/[?#*,\s]/.test(value)
      && !value.includes('\\') && !/\/\.{1,2}(\/|$)/.test(value) && !url.username && !url.password && url.port !== '0'
  } catch { return false }
}

async function save() {
  const row = editing.value
  drawerError.value = ''
  let data: object = { name: name.value, entryUrl: entry.value }
  if (props.clients) {
    const redirectUris = callbacks.value.split('\n').map(s => s.trim()).filter(Boolean)
    if (purpose.value === 'SYSTEM_SPA' && (!redirectUris.length || redirectUris.length > 10 ||
      !redirectUris.every(validCallback) || new Set(redirectUris).size !== redirectUris.length)) {
      drawerError.value = '请填写 1 至 10 个不同的 HTTP 回调，不能带查询参数、片段、通配符或逗号。'
      return
    }
    if (row && purpose.value === 'SYSTEM_SPA' && !await confirm.value?.ask('更新 ' + key.value +
      ' 的回调或范围将撤销该客户端全部现有授权。', '更新配置')) return
    data = purpose.value === 'SYSTEM_SPA' ? { redirectUris, scopes: scopes.value } : { directoryEnabled: directory.value }
    if (!row) data = { ...data, systemId: siteId.value, clientId: key.value, purpose: purpose.value }
  } else if (!row) {
    if (key.value === 'auth-center') {
      drawerError.value = '系统标识不能使用保留名称 auth-center。'
      return
    }
    data = { ...data, systemKey: key.value }
  }
  await change(async () => {
    if (row) await api(base + '/' + row.id, 'PATCH', { ...data, version: row.version })
    else {
      const result = await api<{ clientSecret?: string }>(base, 'POST', data)
      secret.value = result.clientSecret || ''
    }
    editing.value = undefined
  }, row ? '配置已更新。' : '登记成功，当前为停用状态。')
}

const activating = ref<Site>()
const candidates = ref<AdminUser[]>([])
const firstAdminId = ref('')
async function activate() {
  const row = activating.value
  const user = candidates.value.find(item => item.id === firstAdminId.value)
  if (!row || !user || busy.value || !await confirm.value?.ask(
    `启用「${row.name}」并授予 ${user.displayName}（${user.username}）该系统全部功能和数据权限。`, '启用并授权')) return
  await change(async () => {
    await api(base + '/' + row.id + '/status', 'PUT',
      { status: 'ENABLED', version: row.version, firstAdminId: user.id })
    activating.value = undefined
  })
}

async function toggle(row: Client | Site) {
  if ('systemKey' in row && !row.initialized && row.status === 'DISABLED') {
    busy.value = true
    candidates.value = []
    firstAdminId.value = ''
    try {
      let url = '/admin/users?status=ACTIVE&limit=100'
      while (url) {
        const result = await api<Page<AdminUser>>(url)
        candidates.value.push(...result.items)
        url = result.nextCursor ? '/admin/users?status=ACTIVE&limit=100&cursor=' + encodeURIComponent(result.nextCursor) : ''
      }
      activating.value = row
    } catch (e) { error.value = message(e) }
    finally { busy.value = false }
    return
  }
  const status: Entry['status'] = row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED'
  const title = 'clientId' in row ? row.clientId : row.name
  const disabling = status === 'DISABLED'
  if (!await confirm.value?.ask(title + (disabling
    ? ' 将暂停接入，相关授权或凭据将不能继续使用。'
    : ' 将开放已配置的接入能力。'), disabling ? '停用' : '启用', disabling)) return
  secret.value = ''
  await change(() => api(base + '/' + row.id + '/status', 'PUT', { status, version: row.version }))
}

async function rotate(row: Client) {
  if (!await confirm.value?.ask(row.clientId + ' 的旧密钥将立即失效。请先准备好后端切换窗口。', '轮换密钥')) return
  secret.value = ''
  await change(async () => {
    const result = await api<{ clientSecret: string }>(base + '/' + row.id + '/secret-rotation', 'POST', { version: row.version })
    secret.value = result.clientSecret
  })
}

function applyFilter() { void load('', []) }
function copySecret() {
  if (secret.value && navigator.clipboard?.writeText) void navigator.clipboard.writeText(secret.value)
}
</script>

<template>
  <div class="actions">
    <div>
      <h1>{{ clients ? '客户端' : '接入系统' }}</h1>
      <p class="page-sub">{{ clients ? '管理业务浏览器应用（PKCE 公共客户端）与资源服务器（内省与目录机密客户端）。' : '登记业务系统入口与标识，启用前须至少启用一对 SPA 与资源服务器。' }}</p>
    </div>
    <button class="primary" :disabled="busy" @click="edit(null)">{{ clients ? '登记客户端' : '登记系统' }}</button>
  </div>

  <section v-if="secret" class="sheet secret">
    <div class="actions">
      <h2>资源服务器密钥</h2>
      <button type="button" @click="secret = ''">已交付，关闭</button>
    </div>
    <div class="secret-box">
      <code>{{ secret }}</code>
      <button type="button" class="primary" @click="copySecret">复制</button>
    </div>
    <small>仅本次展示，关闭或离开页面后无法再次查看。请通过受控渠道交付后端密钥库，不得写入前端配置。</small>
  </section>

  <section class="sheet">
    <div class="toolbar">
      <div v-if="clients" class="seg" role="tablist">
        <button type="button" :class="{ on: filters.purpose === 'ALL' }" @click="filters.purpose = 'ALL'; applyFilter()">全部</button>
        <button type="button" :class="{ on: filters.purpose === 'SYSTEM_SPA' }" @click="filters.purpose = 'SYSTEM_SPA'; applyFilter()">浏览器应用</button>
        <button type="button" :class="{ on: filters.purpose === 'RESOURCE_SERVER' }" @click="filters.purpose = 'RESOURCE_SERVER'; applyFilter()">资源服务器</button>
      </div>
      <div v-else class="seg" role="tablist">
        <button type="button" :class="{ on: filters.status === 'ALL' }" @click="filters.status = 'ALL'; applyFilter()">全部</button>
        <button type="button" :class="{ on: filters.status === 'ENABLED' }" @click="filters.status = 'ENABLED'; applyFilter()">已启用</button>
        <button type="button" :class="{ on: filters.status === 'DISABLED' }" @click="filters.status = 'DISABLED'; applyFilter()">已停用</button>
      </div>
      <form class="filters" @submit.prevent="applyFilter">
        <input v-model.trim="filters.q" :aria-label="clients ? '搜索客户端' : '搜索系统'" :placeholder="clients ? '搜索客户端 ID' : '搜索系统名称或标识'" maxlength="100">
        <select v-if="clients" v-model="filters.status" aria-label="状态" @change="applyFilter">
          <option value="ALL">全部状态</option>
          <option value="ENABLED">已启用</option>
          <option value="DISABLED">已停用</option>
        </select>
        <button type="submit" :disabled="busy">搜索</button>
      </form>
    </div>

    <table>
      <thead><tr><th>名称与标识</th><th>接入配置</th><th>状态</th><th>操作</th></tr></thead>
      <tbody>
        <tr v-for="r in rows" :key="r.id">
          <td data-label="名称">
            <template v-if="'clientId' in r">{{ r.clientId }}<small>{{ r.purpose === 'SYSTEM_SPA' ? '浏览器应用' : '资源服务器' }} · {{ r.id }}</small></template>
            <template v-else>{{ r.name }}<small class="mono">{{ r.systemKey }} · {{ r.id }}</small></template>
          </td>
          <td data-label="接入配置">
            <template v-if="'clientId' in r">
              <template v-if="r.purpose === 'SYSTEM_SPA'">{{ r.redirectUris.join('，') }}<small class="mono">{{ r.scopes.join(' ') }}</small></template>
              <template v-else>目录{{ r.directoryEnabled ? '已开启' : '已关闭' }}</template>
            </template>
            <template v-else><span class="mono">{{ r.entryUrl }}</span></template>
          </td>
          <td data-label="状态"><span :class="'tag ' + r.status">{{ r.status === 'ENABLED' ? '已启用' : '已停用' }}</span></td>
          <td data-label="操作">
            <div class="actions">
              <button type="button" class="link" :disabled="busy" @click="edit(r)">编辑</button>
              <button type="button" :class="['link', { red: r.status === 'ENABLED' }]" :disabled="busy" @click="toggle(r)">{{ r.status === 'ENABLED' ? '停用' : '启用' }}</button>
              <button v-if="'purpose' in r && r.purpose === 'RESOURCE_SERVER'" type="button" class="link" :disabled="busy" @click="rotate(r)">轮换密钥</button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
    <ListFooter v-bind="{ busy, error, success, cursor, next, empty: !rows.length }" @page="page" @reload="load()" />
  </section>

  <SideDrawer :open="!!activating" title="首次启用系统" @close="activating = undefined">
    <p>{{ activating?.name }} 首次启用时必须指定一名系统管理员。</p>
    <label>首位系统管理员
      <select v-model="firstAdminId" required>
        <option value="">请选择有效账号</option>
        <option v-for="user in candidates" :key="user.id" :value="user.id">{{ user.displayName }}（{{ user.username }}）</option>
      </select>
    </label>
    <template #footer>
      <button type="button" @click="activating = undefined">取消</button>
      <button type="button" class="primary" :disabled="busy || !firstAdminId" @click="activate">启用并授权</button>
    </template>
  </SideDrawer>
  <SideDrawer :open="editing !== undefined" :title="editing ? '编辑配置' : (clients ? '登记客户端' : '登记系统')" @close="editing = undefined">
    <form id="integration-form" class="sheet" style="border:0;padding:0" @submit.prevent="save">
      <label>{{ clients ? '客户端 ID' : '系统标识' }}
        <input v-model.trim="key" required :disabled="!!editing"
          :maxlength="clients ? 100 : 64" :pattern="clients ? '[^:]+' : '[a-z][a-z0-9]*(\-[a-z0-9]+)*'">
      </label>
      <template v-if="clients">
        <label>所属系统
          <select v-model="siteId" required :disabled="!!editing">
            <option value="">请选择系统</option>
            <option v-for="s in sites" :key="s.id" :value="s.id">{{ s.name }} · {{ s.systemKey }}</option>
          </select>
        </label>
        <label>用途
          <select v-model="purpose" :disabled="!!editing" @change="directory = false">
            <option value="SYSTEM_SPA">浏览器应用</option>
            <option value="RESOURCE_SERVER">资源服务器</option>
          </select>
        </label>
        <label v-if="purpose === 'SYSTEM_SPA'">已核验归属的回调地址（每行一个）
          <textarea v-model="callbacks" rows="3" required placeholder="http://应用域名/oauth/callback"></textarea>
        </label>
        <label class="check"><input v-model="directory" type="checkbox">允许读取用户目录</label>
        <small v-if="purpose === 'SYSTEM_SPA'" class="mono">申请范围：{{ scopes.join(' ') }}</small>
      </template>
      <template v-else>
        <label>系统名称<input v-model.trim="name" maxlength="100" required></label>
        <label>已核验归属的入口地址<input v-model.trim="entry" type="url" maxlength="512" pattern="http://.*" required></label>
      </template>
      <p v-if="drawerError" role="alert">{{ drawerError }}</p>
    </form>
    <template #footer>
      <button type="button" @click="editing = undefined">取消</button>
      <button type="submit" form="integration-form" class="primary" :disabled="busy">{{ busy ? '保存中…' : '保存' }}</button>
    </template>
  </SideDrawer>

  <ConfirmAction ref="confirm" />
</template>
