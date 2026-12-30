# scaffold-app 管理端

[系统说明](../README.md) · [交互规则](../../scaffold/frontend/README.md) · [视觉规范](../../standards/frontend-ui.md)

在 `systems/scaffold-app/frontend/` 维护单一 Vue 工程。提供首页、个人信息、成员、角色、权限目录、菜单、操作审计、数据字典、文件管理和存储配置十页。授权码回调核验后访问本人上下文，令牌只留内存。前端仅控制展示。按[接口](../contracts/README.md)处理权限失效与编辑冲突。

## 源码目录

[`src/`](../../../systems/scaffold-app/frontend/src/) 根目录保留应用入口 `main.ts` 和根组件 `App.vue`。查找页面时，先在 `router/pages.ts` 按地址定位页面键，再到 `router/index.ts` 查看对应组件。

| 目录 | 内容 |
| --- | --- |
| `router/` | 页面清单、路由注册和访问守卫接入 |
| `stores/` | Pinia 实例、登录会话、工作区状态和权限判断 |
| `api/` | 请求与权限刷新、系统管理、数据字典和对象存储客户端 |
| `views/home/` | 首页和个人信息 |
| `views/system/` | 成员、角色、权限目录、菜单和操作审计共用的管理页及表单 |
| `views/dictionary/` | 数据字典管理页和编辑器 |
| `views/oss/` | 文件管理、存储配置和上传对话框 |
| `components/` | 多个业务共用的字典选择器和标签。各业务专用组件放在对应的 `views/<业务>/components/` 下 |
| `utils/` | 跨页面复用的显示文案和值格式化函数 |
| `assets/` | 全局主题和对象存储样式 |
| `tests/` | 会话、工作区和数据字典的现有测试 |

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

业务页面按逻辑字段调用 `useDictionary`，跨字段可用 `loadFields` 批量读取。字段以服务端登记为准，获取选项只要求所属页面权限。示例从 `src/views/system/` 引入成员状态字段，筛选值为字符串，写入成员接口仍须转换为布尔值。

```vue
<script setup lang="ts">
import { ref } from 'vue'
import DictChoice from '../../components/DictChoice.vue'
import DictTag from '../../components/DictTag.vue'
import { fields, useDictionary, lookup } from '../../api/dictionary'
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
