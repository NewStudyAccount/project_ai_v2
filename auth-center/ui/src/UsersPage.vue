<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import {
  api, ApiError, message, PASSWORD_HINT, passwordLengthError,
  type AdminPasswordResult, type AdminUser, type Device, type Grant, type Page, type Site,
  type UserCreated, type UserPage, type UserSummary,
} from './api'
import GrantEditor from './GrantEditor.vue'
import type { SystemRole } from './api'
import ConfirmAction from './ConfirmAction.vue'
import ListFooter from './ListFooter.vue'
import SideDrawer from './SideDrawer.vue'

const base = '/admin/users'
const rows = ref<AdminUser[]>([])
const summary = ref<UserSummary>({ total: 0, active: 0, disabled: 0, activeSessions: 0, enabledSystems: 0 })
const busy = ref(false)
const error = ref('')
const success = ref('')
const cursor = ref('')
const history = ref<string[]>([])
const next = ref('')

const filters = reactive({ q: '', status: 'ALL', role: 'ALL' })
const confirm = ref<InstanceType<typeof ConfirmAction>>()
const secretBanner = ref<{ title: string; subtitle: string; value: string }>()

// 抽屉状态
type DrawerMode = '' | 'create' | 'edit' | 'password' | 'access' | 'sessions'
const drawer = ref<DrawerMode>('')
const target = ref<AdminUser | null>(null)
const drawerError = ref('')
const drawerBusy = ref(false)

// 新建 / 编辑字段
const username = ref('')
const displayName = ref('')
const email = ref('')
const phone = ref('')
const avatarUrl = ref('')
const passwordMode = ref<'GENERATED' | 'MANUAL'>('GENERATED')
const manualPassword = ref('')
const confirmPassword = ref('')
const allSystems = ref<Site[]>([])
const selectedSystemKeys = ref<string[]>([])
const selections = ref<Record<string, SystemRole>>({})

// 准入与设备抽屉数据
const grants = ref<Grant[]>([])
const devices = ref<Device[]>([])

function queryUrl(targetCursor: string) {
  const params = new URLSearchParams()
  if (filters.q.trim()) params.set('q', filters.q.trim())
  if (filters.status !== 'ALL') params.set('status', filters.status)
  if (filters.role === 'ADMIN') params.set('isAdmin', 'true')
  else if (filters.role === 'EMPLOYEE') params.set('isAdmin', 'false')
  if (targetCursor) params.set('cursor', targetCursor)
  const qs = params.toString()
  return qs ? `${base}?${qs}` : base
}

async function load(targetCursor = cursor.value, stack = history.value) {
  busy.value = true
  error.value = ''
  try {
    const res = await api<UserPage>(queryUrl(targetCursor))
    rows.value = res.items
    if (res.summary) summary.value = res.summary
    cursor.value = targetCursor
    history.value = stack
    next.value = res.nextCursor ?? ''
  } catch (e) {
    rows.value = []
    error.value = message(e)
  } finally {
    busy.value = false
  }
}

function page(forward: boolean) {
  if (forward) return load(next.value, [...history.value, cursor.value])
  return load(history.value.at(-1) || '', history.value.slice(0, -1))
}

function applyFilter() {
  void load('', [])
}

function clearFilters() {
  filters.q = ''
  filters.status = 'ALL'
  filters.role = 'ALL'
  void load('', [])
}

async function fetchAllSystems() {
  const list: Site[] = []
  let url = '/admin/systems?limit=100'
  while (url) {
    const res = await api<Page<Site>>(url)
    list.push(...res.items)
    url = res.nextCursor ? `/admin/systems?limit=100&cursor=${encodeURIComponent(res.nextCursor)}` : ''
  }
  allSystems.value = list.filter(s => s.status === 'ENABLED')
  selections.value = Object.fromEntries(allSystems.value.map(s => [s.systemKey, 'DEFAULT']))
}

async function openCreate() {
  drawerError.value = ''
  target.value = null
  username.value = ''
  displayName.value = ''
  passwordMode.value = 'GENERATED'
  manualPassword.value = ''
  confirmPassword.value = ''
  selectedSystemKeys.value = []
  drawer.value = 'create'
  allSystems.value = []
  try { await fetchAllSystems() } catch (e) { drawerError.value = message(e) }
}

function openEdit(u: AdminUser) {
  drawerError.value = ''
  target.value = u
  username.value = u.username
  displayName.value = u.displayName
  email.value = u.email || ''
  phone.value = u.phone || ''
  avatarUrl.value = u.avatarUrl || ''
  drawer.value = 'edit'
}

function openPassword(u: AdminUser) {
  drawerError.value = ''
  target.value = u
  passwordMode.value = 'GENERATED'
  manualPassword.value = ''
  confirmPassword.value = ''
  drawer.value = 'password'
}

async function openAccess(u: AdminUser) {
  drawerError.value = ''
  target.value = u
  grants.value = []
  drawer.value = 'access'
  drawerBusy.value = true
  try {
    grants.value = await api<Grant[]>(`${base}/${u.id}/access`)
  } catch (e) {
    drawerError.value = message(e)
  } finally {
    drawerBusy.value = false
  }
}

async function openSessions(u: AdminUser) {
  drawerError.value = ''
  target.value = u
  devices.value = []
  drawer.value = 'sessions'
  drawerBusy.value = true
  try {
    const res = await api<Page<Device>>(`${base}/${u.id}/sessions`)
    devices.value = res.items
  } catch (e) {
    drawerError.value = message(e)
  } finally {
    drawerBusy.value = false
  }
}

function closeDrawer() {
  drawer.value = ''
  drawerError.value = ''
}

async function submitCreate() {
  if (drawerBusy.value) return
  drawerError.value = ''
  if (passwordMode.value === 'MANUAL') {
    const err = passwordLengthError(manualPassword.value)
    if (err) { drawerError.value = err; return }
    if (manualPassword.value !== confirmPassword.value) {
      drawerError.value = '两次输入的初始密码不一致。'
      return
    }
  }
  const initialGrants = selectedSystemKeys.value.map(systemKey => ({ systemKey, role: selections.value[systemKey] }))
  const elevated = initialGrants.filter(g => g.role === 'ADMIN')
  if (elevated.length && !await confirm.value?.ask(
    `${username.value} 将获得以下系统的全部功能和数据权限：${elevated.map(g => g.systemKey).join('、')}`, '授予管理员')) return
  drawerBusy.value = true
  success.value = ''
  try {
    const body: Record<string, unknown> = {
      username: username.value.trim(),
      displayName: displayName.value.trim(),
      passwordMode: passwordMode.value,
    }
    if (passwordMode.value === 'MANUAL') body.password = manualPassword.value
    if (initialGrants.length) body.initialGrants = initialGrants
    const res = await api<UserCreated>(base, 'POST', body)
    if (res.initialPassword) {
      secretBanner.value = {
        title: `新账号 ${res.user.displayName}（${res.user.username}）的初始密码`,
        subtitle: '账号已直接生效（ACTIVE），仅本次展示，请通过已核验渠道交付员工。',
        value: res.initialPassword,
      }
    }
    closeDrawer()
    success.value = `账号「${res.user.displayName}」已创建并生效。`
    await load()
  } catch (e) {
    drawerError.value = message(e)
  } finally {
    manualPassword.value = confirmPassword.value = ''
    drawerBusy.value = false
  }
}

async function submitEdit() {
  if (!target.value) return
  drawerError.value = ''
  drawerBusy.value = true
  success.value = ''
  try {
    await api(`${base}/${target.value.id}`, 'PATCH', {
      displayName: displayName.value.trim(),
      version: target.value.version,
      phone: phone.value.trim() || null,
      email: email.value.trim() || null,
      avatarUrl: avatarUrl.value.trim() || null,
    })
    closeDrawer()
    success.value = '员工资料已更新。'
    await load()
  } catch (e) {
    drawerError.value = message(e)
    if (e instanceof ApiError && e.status === 409) await load()
  } finally {
    drawerBusy.value = false
  }
}

async function submitAdminPassword() {
  if (!target.value) return
  drawerError.value = ''
  if (passwordMode.value === 'MANUAL') {
    const err = passwordLengthError(manualPassword.value)
    if (err) { drawerError.value = err; return }
    if (manualPassword.value !== confirmPassword.value) {
      drawerError.value = '两次输入的新密码不一致。'
      return
    }
  }
  const u = target.value
  drawerBusy.value = true
  success.value = ''
  try {
    const body: Record<string, unknown> = {
      version: u.version,
      passwordMode: passwordMode.value,
    }
    if (passwordMode.value === 'MANUAL') body.newPassword = manualPassword.value
    const res = await api<AdminPasswordResult>(`${base}/${u.id}/password`, 'PUT', body)
    if (res.generatedPassword) {
      secretBanner.value = {
        title: `员工 ${u.displayName}（${u.username}）的新密码`,
        subtitle: '新密码已立即生效且该员工全部设备已强制下线，仅本次展示。',
        value: res.generatedPassword,
      }
    }
    closeDrawer()
    success.value = `已修改「${u.displayName}」的密码并强制撤销全部设备会话。`
    await load()
  } catch (e) {
    drawerError.value = message(e)
    if (e instanceof ApiError && e.status === 409) await load()
  } finally {
    manualPassword.value = confirmPassword.value = ''
    drawerBusy.value = false
  }
}

async function toggleGrant(g: Grant, role: SystemRole | null) {
  if (!target.value || drawerBusy.value) return
  const u = target.value
  const action = !role ? '撤销授权' : role === 'ADMIN' ? '授予管理员' : '降为初始角色'
  const impact = !role ? '无法再进入该系统' : role === 'ADMIN' ? '获得全部功能和数据权限' : '失去管理员权限，保留额外角色'
  if ((g.granted || role === 'ADMIN') && !await confirm.value?.ask(
    `${u.username} 在「${g.system.name}」将${impact}。原有授权立即失效。`, action)) return
  drawerBusy.value = true
  drawerError.value = ''
  try {
    await api(`${base}/${u.id}/access/${g.system.systemKey}`, 'PUT', {
      version: g.version,
      role,
    })
    grants.value = await api<Grant[]>(`${base}/${u.id}/access`)
    await load()
  } catch (e) {
    drawerError.value = message(e)
    if (e instanceof ApiError && e.status === 409) {
      grants.value = await api<Grant[]>(`${base}/${u.id}/access`).catch(() => grants.value)
    }
  } finally {
    drawerBusy.value = false
  }
}

async function revokeSession(device?: Device) {
  if (!target.value || drawerBusy.value) return
  const u = target.value
  const label = device ? device.deviceLabel : '全部设备'
  if (!await confirm.value?.ask(`确认强制退出 ${u.username} 的${label}？关联的系统授权将立即失效。`, '撤销会话')) return
  drawerBusy.value = true
  drawerError.value = ''
  try {
    await api(`${base}/${u.id}/sessions${device ? '/' + device.sessionId : ''}`, 'DELETE')
    const res = await api<Page<Device>>(`${base}/${u.id}/sessions`)
    devices.value = res.items
    await load()
  } catch (e) {
    drawerError.value = message(e)
  } finally {
    drawerBusy.value = false
  }
}

async function toggleStatus(u: AdminUser) {
  const disabling = u.status === 'ACTIVE'
  const text = disabling
    ? `${u.username} 将停用：保留当前密码凭据，立即撤销全部系统授权、设备会话和授权；恢复后可直接凭原密码登录，但须重新分配准入。`
    : `${u.username} 将恢复为正常账号（ACTIVE），可直接使用原密码登录；停用前撤销的系统授权不会自动恢复，请按需重新分配。`
  if (!await confirm.value?.ask(text, disabling ? '停用账号' : '恢复账号', disabling)) return
  secretBanner.value = undefined
  busy.value = true
  error.value = success.value = ''
  try {
    await api(`${base}/${u.id}/status`, 'PUT', {
      version: u.version,
      status: disabling ? 'DISABLED' : 'ACTIVE',
    })
    success.value = disabling ? `已停用「${u.displayName}」。` : `已恢复「${u.displayName}」。`
    await load()
  } catch (e) {
    error.value = message(e)
    if (e instanceof ApiError && e.status === 409) await load()
  } finally {
    busy.value = false
  }
}

function copySecret() {
  if (secretBanner.value && navigator.clipboard?.writeText) {
    void navigator.clipboard.writeText(secretBanner.value.value)
  }
}

onMounted(() => void load())
</script>

<template>
  <div class="actions">
    <div>
      <h1>员工账号</h1>
      <p class="page-sub">建号即生效，支持管理员直接修改普通员工密码；停用保留原密码凭据。</p>
    </div>
    <button class="primary" :disabled="busy" @click="openCreate">新建账号</button>
  </div>

  <section v-if="secretBanner" class="sheet secret" aria-label="一次性凭据展示">
    <div class="actions">
      <div>
        <h2>{{ secretBanner.title }}</h2>
        <small>{{ secretBanner.subtitle }}</small>
      </div>
      <button type="button" @click="secretBanner = undefined">已交付，关闭</button>
    </div>
    <div class="secret-box">
      <code>{{ secretBanner.value }}</code>
      <button type="button" class="primary" @click="copySecret">复制</button>
    </div>
    <small>关闭或离开页面后无法再次查看，不会写入日志或审计详情。</small>
  </section>

  <div class="kpi-strip" aria-label="账号概览">
    <div class="kpi-cell"><small>全部账号</small><strong>{{ summary.total }}</strong></div>
    <div class="kpi-cell"><small>正常可用</small><strong style="color:var(--ui-success)">{{ summary.active }}</strong></div>
    <div class="kpi-cell"><small>已停用</small><strong style="color:var(--ui-neutral)">{{ summary.disabled }}</strong></div>
    <div class="kpi-cell"><small>在线会话 / 启用系统</small><strong>{{ summary.activeSessions }} / {{ summary.enabledSystems }}</strong></div>
  </div>

  <section class="sheet">
    <div class="toolbar">
      <div class="seg" role="tablist" aria-label="账号状态筛选">
        <button type="button" :class="{ on: filters.status === 'ALL' }" @click="filters.status = 'ALL'; applyFilter()">全部 <em>{{ summary.total }}</em></button>
        <button type="button" :class="{ on: filters.status === 'ACTIVE' }" @click="filters.status = 'ACTIVE'; applyFilter()">正常 <em>{{ summary.active }}</em></button>
        <button type="button" :class="{ on: filters.status === 'DISABLED' }" @click="filters.status = 'DISABLED'; applyFilter()">已停用 <em>{{ summary.disabled }}</em></button>
      </div>
      <form class="filters" @submit.prevent="applyFilter">
        <input v-model.trim="filters.q" aria-label="搜索员工" placeholder="搜索展示名、登录名或 18 位 ID" maxlength="100">
        <select v-model="filters.role" aria-label="账号类型" @change="applyFilter">
          <option value="ALL">全部类型</option>
          <option value="EMPLOYEE">普通员工</option>
          <option value="ADMIN">中心管理员</option>
        </select>
        <button type="submit" :disabled="busy">搜索</button>
        <button v-if="filters.q || filters.status !== 'ALL' || filters.role !== 'ALL'" type="button" @click="clearFilters">重置</button>
      </form>
    </div>

    <table>
      <thead>
        <tr>
          <th>员工</th>
          <th>账号类型</th>
          <th>状态</th>
          <th>系统授权</th>
          <th>在线设备</th>
          <th>管理操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="u in rows" :key="u.id">
          <td data-label="员工">{{ u.displayName }}<small class="mono">{{ u.username }} · {{ u.id }}</small></td>
          <td data-label="账号类型">
            <span v-if="u.isAdmin" class="tag admin">中心管理员</span>
            <span v-else class="tag">普通员工</span>
          </td>
          <td data-label="状态">
            <span :class="'tag ' + u.status">{{ u.status === 'ACTIVE' ? '正常' : '已停用' }}</span>
          </td>
          <td data-label="系统授权">
            <button v-if="u.isAdmin" type="button" class="link" :disabled="busy" @click="openAccess(u)">默认准入 {{ u.grantedSystemCount }} · 系统授权</button>
            <button v-else type="button" class="link" :disabled="busy" @click="openAccess(u)">已授 {{ u.grantedSystemCount }}</button>
          </td>
          <td data-label="在线设备">
            <span v-if="u.isAdmin">{{ u.activeSessionCount }} 台</span>
            <button v-else type="button" class="link" :disabled="busy" @click="openSessions(u)">{{ u.activeSessionCount }} 台设备</button>
          </td>
          <td data-label="管理操作">
            <span v-if="u.isAdmin">中心管理员 · 受保护</span>
            <div v-else class="actions">
              <button type="button" class="link" :disabled="busy" @click="openEdit(u)">编辑</button>
              <button type="button" class="link" :disabled="busy" @click="openPassword(u)">修改密码</button>
              <button type="button" class="link" :disabled="busy" @click="openAccess(u)">系统授权</button>
              <button type="button" :class="['link', { red: u.status === 'ACTIVE' }]" :disabled="busy" @click="toggleStatus(u)">
                {{ u.status === 'ACTIVE' ? '停用' : '恢复' }}
              </button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
    <ListFooter v-bind="{ busy, error, success, cursor, next, empty: !rows.length }" @page="page" @reload="load()" />
  </section>

  <!-- 新建账号抽屉 -->
  <SideDrawer :open="drawer === 'create'" title="新建员工账号" @close="closeDrawer">
    <div class="info-box">创建后账号立即为正常状态（ACTIVE），员工可直接凭初始密码登录，无需激活码。</div>
    <form id="create-user-form" class="sheet" style="border:0;padding:0" @submit.prevent="submitCreate">
      <label>登录名<input v-model.trim="username" pattern="[a-zA-Z0-9._\-]{3,64}" required placeholder="3–64 位字母、数字、点、下划线或连字符"></label>
      <label>展示名<input v-model.trim="displayName" maxlength="100" pattern=".*\S.*" required></label>
      <div>
        <small style="margin-bottom:6px">初始密码设置方式</small>
        <div class="mode-switch">
          <button type="button" :class="{ on: passwordMode === 'GENERATED' }" @click="passwordMode = 'GENERATED'">一键生成（推荐）</button>
          <button type="button" :class="{ on: passwordMode === 'MANUAL' }" @click="passwordMode = 'MANUAL'">手动输入</button>
        </div>
      </div>
      <div v-if="passwordMode === 'GENERATED'" class="info-box">提交后由服务端生成 14 位强密码并在页面顶部安全区一次性展示。</div>
      <template v-else>
        <label>初始密码<input v-model="manualPassword" type="password" autocomplete="new-password" required></label>
        <label>确认初始密码<input v-model="confirmPassword" type="password" autocomplete="new-password" required></label>
        <small>{{ PASSWORD_HINT }}</small>
      </template>
      <div v-if="allSystems.length">
        <small style="margin-bottom:6px">系统授权（可选，勾选后默认授予初始角色）</small>
        <div v-for="s in allSystems" :key="s.id" class="list-item">
          <label class="check" style="display:flex;font-weight:400">
            <input v-model="selectedSystemKeys" type="checkbox" :value="s.systemKey" @change="selections[s.systemKey] = 'DEFAULT'">
            <span>{{ s.name }} <small class="mono" style="display:inline">{{ s.systemKey }}</small></span>
          </label>
          <label v-if="selectedSystemKeys.includes(s.systemKey)">系统角色
            <select v-model="selections[s.systemKey]">
              <option value="DEFAULT">初始角色</option><option value="ADMIN">系统管理员</option>
            </select>
          </label>
        </div>
      </div>
      <p v-if="drawerError" role="alert">{{ drawerError }}</p>
    </form>
    <template #footer>
      <button type="button" @click="closeDrawer">取消</button>
      <button type="submit" form="create-user-form" class="primary" :disabled="drawerBusy">{{ drawerBusy ? '创建中…' : '创建账号' }}</button>
    </template>
  </SideDrawer>

  <!-- 编辑员工资料抽屉 -->
  <SideDrawer :open="drawer === 'edit'" title="编辑员工资料" @close="closeDrawer">
    <form id="edit-user-form" class="sheet" style="border:0;padding:0" @submit.prevent="submitEdit">
      <label>登录名<input :value="username" disabled></label>
      <label>展示名<input v-model.trim="displayName" maxlength="100" pattern=".*\S.*" required></label>
      <label>邮箱<input v-model.trim="email" type="email" maxlength="254"></label>
      <label>电话<input v-model.trim="phone" maxlength="32"></label>
      <label>头像地址<input v-model.trim="avatarUrl" type="url" pattern="http://.*" maxlength="512"></label>
      <p v-if="drawerError" role="alert">{{ drawerError }}</p>
    </form>
    <template #footer>
      <button type="button" @click="closeDrawer">取消</button>
      <button type="submit" form="edit-user-form" class="primary" :disabled="drawerBusy">{{ drawerBusy ? '保存中…' : '保存资料' }}</button>
    </template>
  </SideDrawer>

  <!-- 管理员直接修改密码抽屉 -->
  <SideDrawer :open="drawer === 'password'" :title="'修改密码 · ' + (target?.displayName || '')" @close="closeDrawer">
    <div class="warn-box">提交后新密码立即生效，将强制撤销该员工全部在线设备会话及业务授权，保留已分配的系统授权。</div>
    <form id="admin-pwd-form" class="sheet" style="border:0;padding:0" @submit.prevent="submitAdminPassword">
      <div class="mode-switch">
        <button type="button" :class="{ on: passwordMode === 'GENERATED' }" @click="passwordMode = 'GENERATED'">一键生成（推荐）</button>
        <button type="button" :class="{ on: passwordMode === 'MANUAL' }" @click="passwordMode = 'MANUAL'">手动输入</button>
      </div>
      <div v-if="passwordMode === 'GENERATED'" class="info-box">提交后由服务端生成新强密码并在顶部安全区一次性展示。</div>
      <template v-else>
        <label>新密码<input v-model="manualPassword" type="password" autocomplete="new-password" required></label>
        <label>确认新密码<input v-model="confirmPassword" type="password" autocomplete="new-password" required></label>
        <small>{{ PASSWORD_HINT }}</small>
      </template>
      <p v-if="drawerError" role="alert">{{ drawerError }}</p>
    </form>
    <template #footer>
      <button type="button" @click="closeDrawer">取消</button>
      <button type="submit" form="admin-pwd-form" class="danger" :disabled="drawerBusy">{{ drawerBusy ? '提交中…' : '确认修改并强制下线' }}</button>
    </template>
  </SideDrawer>

  <!-- 系统授权抽屉 -->
  <SideDrawer :open="drawer === 'access'" :title="'系统授权 · ' + (target?.displayName || '')" @close="closeDrawer">
    <div class="info-box">初始角色的权限由目标系统配置。系统管理员拥有该系统全部功能和数据权限。中心管理员默认获得初始角色。</div>
    <div v-if="target?.status === 'DISABLED'" class="warn-box">该账号当前已停用，禁止授予系统授权。</div>
    <p v-if="drawerError" role="alert">{{ drawerError }}</p>
    <p v-if="drawerBusy" role="status">正在更新…</p>
    <GrantEditor v-for="g in grants" :key="g.system.systemKey" :grant="g"
      :protected-account="!!target?.isAdmin" :disabled="drawerBusy || target?.status === 'DISABLED'"
      @save="toggleGrant" />
    <p v-if="!drawerBusy && !grants.length && !drawerError">尚未登记业务系统。</p>
    <template #footer>
      <button type="button" @click="closeDrawer">完成</button>
    </template>
  </SideDrawer>

  <!-- 员工登录设备抽屉 -->
  <SideDrawer :open="drawer === 'sessions'" :title="'登录设备 · ' + (target?.displayName || '')" @close="closeDrawer">
    <div class="actions">
      <small>共 {{ devices.length }} 个有效中心会话</small>
      <button type="button" class="danger" :disabled="drawerBusy || !devices.length" @click="revokeSession()">退出全部设备</button>
    </div>
    <p v-if="drawerError" role="alert">{{ drawerError }}</p>
    <p v-if="drawerBusy" role="status">正在读取…</p>
    <div v-for="d in devices" :key="d.sessionId" class="list-item">
      <div>
        <strong>{{ d.deviceLabel }}</strong>
        <small class="mono">{{ d.sessionId }}</small>
        <small>最近活动：{{ new Date(d.lastSeenAt).toLocaleString() }}</small>
      </div>
      <button type="button" class="link red" :disabled="drawerBusy" @click="revokeSession(d)">强制退出</button>
    </div>
    <p v-if="!drawerBusy && !devices.length && !drawerError">该员工当前无在线设备会话。</p>
    <template #footer>
      <button type="button" @click="closeDrawer">关闭</button>
    </template>
  </SideDrawer>

  <ConfirmAction ref="confirm" />
</template>
