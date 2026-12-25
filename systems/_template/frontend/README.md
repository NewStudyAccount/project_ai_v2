# Vue 前端目录

[系统说明](../README.md) · [项目结构](../../../PROJECT_STRUCTURE.md) · [前端视觉与交互规范](../../../FRONTEND_DESIGN.md) · [固定版本](../../../TECH_STACK.md) · [接口契约](../contracts/README.md)

前端负责本系统的展示、交互、请求和状态管理。作为 OAuth 公共客户端，使用授权码 + PKCE 登录并处理本站回调；通过 `Authorization: Bearer` 携带 access token 调用本系统 API。统一登录页面由[认证中心](../../../docs/auth-center/README.md)维护。前端通过本系统当前用户接口获取本地菜单与权限，区分未登录、权限不足和服务不可用。access token 和 refresh token 只保存在内存，不写入 Web Storage。退出时明确区分退出当前浏览器本站全部标签页和退出当前浏览器全部系统。以下目录相对于本系统根目录，按需创建。

按[统一技术栈](../../../TECH_STACK.md)和[认证接入契约](../../../docs/auth-center/contracts.md)使用 Fetch 和 Bearer access token。浏览器端不配置客户端密钥。需要跨页面共享状态时，Pinia 只管理展示所需的用户和菜单信息，不持久化令牌。

前端根据令牌响应的 `expires_in` 串行续期，用中心返回的新令牌对替换旧值。权限和内省由后端判定。刷新结果不明时丢弃旧令牌对并重新授权，不重复提交。退出时同源标签页只传播退出通知。内省故障导致 503 时提示稍后重试，不触发重新登录或自动重放写请求。

## 目录树

```text
frontend/
├── .nvmrc
├── .npmrc
├── package.json
├── package-lock.json
├── index.html
├── vite.config.ts
├── tsconfig.json
├── public/
└── src/
    ├── main.ts
    ├── App.vue
    ├── router/
    ├── layouts/
    ├── assets/
    ├── shared/
    │   ├── api/http.ts
    │   ├── components/
    │   ├── composables/
    │   └── types/
    └── features/<module>/
        ├── pages/
        ├── components/
        ├── api/
        ├── types/
        ├── composables/
        └── stores/
```

## 新代码放在哪里

| 位置 | 职责 | 示例 |
| --- | --- | --- |
| `main.ts`、`App.vue` | 创建应用、注册插件、挂载根视图 | 应用入口 |
| `router/`、`layouts/` | 页面导航、路由守卫和通用布局 | 工作台布局 |
| `features/<module>/pages/` | 路由页面与用户操作流程 | `CatalogPage.vue` |
| 模块内 `components/` | 当前业务专用组件 | `CatalogFilters.vue` |
| 模块内 `api/` 与 `types/` | 调用接口、声明请求与响应类型 | `catalog.ts`、`CatalogItem` |
| 模块内 `composables/` 与 `stores/` | 封装可复用逻辑、维护跨页面共享状态 | `useCatalogSearch.ts` |
| `shared/api/http.ts` | 封装 Fetch、超时、请求取消和错误解析 | 公共请求方法 |
| 其他 `shared/` 子目录 | 跨模块复用的组件、组合式函数及类型 | 通用分页组件 |
| `src/assets/`、`public/` | 分别存放参与构建和原样发布的静态资源 | 样式、图标、站点文件 |

以商品查询为例，页面通过组合式函数调用模块 API，模块 API 复用公共请求方法。搜索词等局部状态留在页面。切换筛选条件时取消旧请求或丢弃过期结果。共享目录不能反向依赖具体业务模块。

## 验证

单元测试和组件测试紧邻被测文件，命名为 `*.spec.ts`。例如 `CatalogFilters.vue` 配套 `CatalogFilters.spec.ts`。组件测试使用 jsdom，检查事件、加载、空数据和失败后的恢复操作。

初始化时在 `package.json` 定义 `type-check`、`test`、`build`，分别执行 `vue-tsc --noEmit`、`vitest run`、`vite build`。首次生成并提交锁文件后，在 `frontend/` 下执行以下命令。

```powershell
npm ci
npm run type-check
npm run test
npm run build
```

页面交互变更还需在浏览器核对实际请求和主要操作路径。所有 `VITE_` 变量按公开信息处理。
