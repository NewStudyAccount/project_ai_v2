# scaffold-app 管理端

[系统说明](../README.md) · [前端开发规范](../../standards/frontend.md) · [交互规则](../../scaffold/frontend/README.md)

在 `systems/scaffold-app/frontend/` 维护单一 Vue 工程。提供首页、个人信息、成员、角色、权限目录、菜单、操作审计、数据字典、文件管理和存储配置十页。授权码回调核验后访问本人上下文，令牌只留内存。前端仅控制展示。按[接口](../contracts/README.md)处理权限失效与编辑冲突。

## 页面与路由

路由文件位于 [router/modules/](../../../systems/scaffold-app/frontend/src/router/modules/)，页面路径相对于 [views/](../../../systems/scaffold-app/frontend/src/views/)。成员、角色、权限、菜单和审计五页接收 `page` 参数，其余页面独立加载。

| 功能 | 路由文件 | 页面键 | 地址 | 页面组件 |
| --- | --- | --- | --- | --- |
| 首页 | `home.ts` | `home` | `/home` | `home/HomePage.vue` |
| 个人信息 | `profile.ts` | `profile` | `/profile` | `profile/ProfilePage.vue` |
| 成员管理 | `system.ts` | `member` | `/system/members` | `system/member/MemberPage.vue` |
| 角色管理 | `system.ts` | `role` | `/system/roles` | `system/role/RolePage.vue` |
| 权限目录 | `system.ts` | `permission` | `/system/permissions` | `system/permission/PermissionPage.vue` |
| 菜单管理 | `system.ts` | `menu` | `/system/menus` | `system/menu/MenuPage.vue` |
| 数据字典 | `system.ts` | `dictionary` | `/system/dictionaries` | `system/dictionary/DictionaryPage.vue` |
| 操作审计 | `system.ts` | `audit` | `/system/audit` | `system/audit/AuditPage.vue` |
| 文件管理 | `oss.ts` | `ossFile` | `/oss/files` | `oss/file/FilePage.vue` |
| 存储配置 | `oss.ts` | `ossStorage` | `/oss/storages` | `oss/storage/StoragePage.vue` |

## 源码目录

[前端工程](../../../systems/scaffold-app/frontend/)遵循[通用目录模板](../../standards/frontend.md#通用目录模板)。首页和个人信息共用会话、`/me` 上下文和角色展示组件 `AccountRoles.vue`。系统管理和对象存储按功能分别维护接口与类型，业务字段以 [OpenAPI 契约](../contracts/openapi.yaml) 为准。本地 ID 和版本号均按字符串处理。

| 功能 | 本系统的文件与职责 |
| --- | --- |
| 系统管理 | `views/system/components/` 提供列表、详情弹窗和提交确认。成员管理使用 [api/system/member.ts](../../../systems/scaffold-app/frontend/src/api/system/member.ts) 和 [types/system/member.ts](../../../systems/scaffold-app/frontend/src/types/system/member.ts)，其余五个功能按同名路径对应 |
| 数据字典 | `views/system/dictionary/` 维护字典，`components/dictionary/` 提供跨模块选择器与标签。`stores/system/dictionary.ts` 管理批量加载、缓存、跨标签页失效和权限变更清理 |
| 对象存储 | `views/oss/components/` 提供浮层与分页。`api/oss/common.ts` 和 `types/oss/common.ts` 维护共用请求处理、分页与版本类型。`stores/oss/storage.ts` 管理顶栏和两个存储相关页面共用的默认存储，切换账号时清空 |
| 业务工具 | `utils/system/` 维护字段展示、字典选项、菜单树和权限差异计算。`utils/oss/error.ts` 处理对象存储错误提示与冲突判断 |

<details>
<summary>查看完整目录（省略依赖目录和构建产物）</summary>

```text
frontend/
├── public/
│   └── mark.svg
├── src/
│   ├── api/
│   │   ├── oss/
│   │   │   ├── common.ts
│   │   │   ├── file.ts
│   │   │   └── storage.ts
│   │   ├── system/
│   │   │   ├── audit.ts
│   │   │   ├── dictionary.ts
│   │   │   ├── member.ts
│   │   │   ├── menu.ts
│   │   │   ├── permission.ts
│   │   │   └── role.ts
│   │   └── client.ts
│   ├── assets/
│   │   ├── oss.css
│   │   └── theme.css
│   ├── components/
│   │   ├── account/
│   │   │   └── AccountRoles.vue
│   │   └── dictionary/
│   │       ├── DictChoice.vue
│   │       └── DictTag.vue
│   ├── router/
│   │   ├── modules/
│   │   │   ├── home.ts
│   │   │   ├── oss.ts
│   │   │   ├── profile.ts
│   │   │   └── system.ts
│   │   ├── index.ts
│   │   └── pages.ts
│   ├── stores/
│   │   ├── oss/
│   │   │   └── storage.ts
│   │   ├── system/
│   │   │   └── dictionary.ts
│   │   ├── pinia.ts
│   │   ├── session.ts
│   │   └── workspace.ts
│   ├── tests/
│   │   ├── dictionary.spec.ts
│   │   ├── session.spec.ts
│   │   └── workspace.spec.ts
│   ├── types/
│   │   ├── oss/
│   │   │   ├── common.ts
│   │   │   ├── file.ts
│   │   │   └── storage.ts
│   │   ├── system/
│   │   │   ├── audit.ts
│   │   │   ├── dictionary.ts
│   │   │   ├── member.ts
│   │   │   ├── menu.ts
│   │   │   ├── permission.ts
│   │   │   └── role.ts
│   │   ├── common.ts
│   │   └── workspace.ts
│   ├── utils/
│   │   ├── oss/
│   │   │   └── error.ts
│   │   ├── system/
│   │   │   ├── dictionary.ts
│   │   │   ├── display.ts
│   │   │   ├── menu.ts
│   │   │   └── permission.ts
│   │   ├── date.ts
│   │   ├── file.ts
│   │   └── format.ts
│   ├── views/
│   │   ├── home/
│   │   │   └── HomePage.vue
│   │   ├── oss/
│   │   │   ├── components/
│   │   │   │   ├── Overlay.vue
│   │   │   │   └── Pager.vue
│   │   │   ├── file/
│   │   │   │   ├── FilePage.vue
│   │   │   │   └── UploadDialog.vue
│   │   │   └── storage/
│   │   │       └── StoragePage.vue
│   │   ├── profile/
│   │   │   └── ProfilePage.vue
│   │   └── system/
│   │       ├── audit/
│   │       │   └── AuditPage.vue
│   │       ├── components/
│   │       │   ├── EditorDialog.vue
│   │       │   └── SystemList.vue
│   │       ├── dictionary/
│   │       │   ├── DictionaryEditor.vue
│   │       │   └── DictionaryPage.vue
│   │       ├── member/
│   │       │   ├── MemberEditor.vue
│   │       │   └── MemberPage.vue
│   │       ├── menu/
│   │       │   ├── MenuEditor.vue
│   │       │   ├── MenuForm.vue
│   │       │   └── MenuPage.vue
│   │       ├── permission/
│   │       │   └── PermissionPage.vue
│   │       └── role/
│   │           ├── GrantTree.vue
│   │           ├── RoleEditor.vue
│   │           └── RolePage.vue
│   ├── App.vue
│   └── main.ts
├── .npmrc
├── .nvmrc
├── index.html
├── package-lock.json
├── package.json
├── tsconfig.json
└── vite.config.ts
```

</details>

## 开发与验证

按 `.nvmrc` 和 `packageManager` 选择 Node 与 npm，项目 `.npmrc` 启用 `save-exact=true`。在 `systems/scaffold-app/frontend/` 运行 `npm ci`、`npm ls --depth=0`、`npm run type-check`、`npm test` 和 `npm run build`。当前基线未配置独立 lint 脚本。主题集中在 src/assets/theme.css 并统一映射 Element Plus。

按[后端构建与启动](../backend/README.md#构建与启动)准备服务。运行 `npm run dev`，使用 `http://localhost:5174/`。Vite 将 /api/scaffold-app 代理至本机网关 18100 并移除 Cookie。生产托管须支持 SPA 路由回退和 API 同源转发。VITE_ISSUER 默认使用本地中心，VITE_DIRECTORY 仅在双方都已开通目录时设为 true。前端配置不含机密客户端凭据。

## 回归清单

- 自动化测试覆盖会话回调、声明核对、续期、权限变化、菜单切换草稿、树选择、筛选、失败重试及写入防重。测试替身只在 spec 文件中使用，不进入应用入口。
- 浏览器以真实准入身份进入十页，核对初始角色、只读与 ADMIN 三种视图，按键盘完成焦点切换、取消确认与复位。以另一设备撤回权限，验证聚焦刷新、旧响应丢弃、标签清理和重新请求拒绝。
- 在 1440、1024、768、390、320px、200% 缩放及减少动效下核对筛选、表格、抽屉、二次确认和错误恢复。真实联调结果单独记录。

## 对象存储

管理员在 [存储配置](../oss/README.md)（`/oss/storages`）维护服务、凭据和默认项。首次接入先按[后端说明](../backend/README.md#网关检查)登记可信地址和主密钥。公共前缀包含桶路径，连接测试会写入、读取并删除探测对象。停用和切换不迁移已有文件。

文件管理（`/oss/files`）按独立权限展示上传、引用和删除操作，列表使用服务端统计和游标。管理端上传长期保存，临时页签展示业务暂存的到期时间。图片和 PDF 预览、复制及下载直接访问公共链接，不附加系统令牌。跨域下载行为取决于公共来源的响应头。默认项或版本发生冲突时须刷新核对后重新确认，未完成上传不自动重放。

## 数据字典

路由 `/system/dictionaries`。查看需要 `sys.dictionary.read`，编辑业务字典须同时具备 ADMIN 和 `sys.dictionary.write`。查看变更记录另需 `sys.audit.read`。系统内置值仅能查看、导出或复制为业务字典。管理页只读展示字段绑定及引用数，新增消费方见[模块接入](../backend/README.md#字典模块接入)。

业务页面按逻辑字段调用 `useDictionary`，跨字段可用 `loadFields` 批量读取。字段以服务端登记为准，获取选项只要求所属页面权限。示例从 `src/views/system/member/` 引入成员状态字段，筛选值为字符串，写入成员接口仍须转换为布尔值。

```vue
<script setup lang="ts">
import { ref } from 'vue'
import DictChoice from '../../../components/dictionary/DictChoice.vue'
import DictTag from '../../../components/dictionary/DictTag.vue'
import { fields, useDictionary, lookup } from '../../../stores/system/dictionary'
const status = ref('')
const { view, error, refresh } = useDictionary(fields.member)
</script>
<template>
  <button v-if="error" @click="refresh">重新加载状态</button>
  <DictChoice v-model="status" :view="view" history placeholder="全部" />
  <DictTag v-if="status" :option="lookup(fields.member,status)" :value="status" show-state />
</template>
```

`DictChoice` 默认下拉，`mode` 可选 `radio`、`multiple` 或 `cascade`。多选绑定字符串数组，级联保存叶子值。仅新建表单传 `initial`，历史筛选传 `history`，详情使用 `DictTag`。字典快照只存在内存中，提交后发布失效通知，重新聚焦时核对版本。

回归时核对五套内置值、同名自由文本与菜单分支。业务字典覆盖分层移动、引用拦截、默认选择、复制、导入导出、失权清理、双窗过期重读与二次确认。窄屏打开字典列表选择器后，使用键盘或触屏完成编辑并确认焦点返回。

首页按当前可见菜单展示入口，个人信息仅展示本人。系统角色由中心维护，成员页只编辑附加角色。初始角色可配置普通规则，首页与个人信息锁定。管理员角色只读，自动覆盖新增有效权限。本人上下文核验失败清除旧菜单和标签，写入失败不自动重放。
