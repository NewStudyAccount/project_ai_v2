# HTTP 接口契约目录

[系统说明](../README.md) · [项目结构](../../../PROJECT_STRUCTURE.md) · [固定版本](../../../TECH_STACK.md) · [Java 后端](../backend/README.md) · [Vue 前端](../frontend/README.md)

本目录维护当前业务系统提供的 HTTP 接口及合成示例。前端、后端和其他系统的调用方共用这份定义。认证中心提供的接口以[认证中心契约](../../../docs/auth-center/contracts.md)为准，其他外部接口在系统说明中链接到提供方。首个 HTTP 接口落地时再创建以下文件。

## 目录树

```text
contracts/
├── README.md
├── openapi.yaml
├── paths/
│   └── <module>.yaml
├── components/
│   ├── schemas/
│   ├── parameters/
│   └── responses/
└── examples/
    └── <module>/
```

| 位置 | 写入内容 |
| --- | --- |
| `openapi.yaml` | 契约入口、规范版本、API 版本、路径索引和鉴权声明 |
| `paths/` | 模块下各操作的方法、唯一 `operationId`、权限、请求参数与响应。受保护操作标明所需 scope、普通或敏感级别 |
| `components/schemas/` | 请求体、响应体、枚举与字段约束 |
| `components/parameters/` | 复用的分页、排序及路径参数 |
| `components/responses/` | 公共错误响应与响应头 |
| `examples/` | 可用于联调的成功、空数据及失败示例，禁止真实个人数据 |

## 文件如何关联

假设 `paths/catalog.yaml` 顶层包含一个名为 `items` 的路径项，该项下定义 `get` 操作。在入口文件的 `paths` 中按下例引用。这里只展示关联方式。

```yaml
paths:
  /catalog/items:
    $ref: './paths/catalog.yaml#/items'
```

`$ref` 的文件路径相对于当前引用文件解析。例如 `paths/catalog.yaml` 引用模型时使用 `../components/schemas/CatalogItem.yaml`。新增操作前先查找已存在的模型，避免同名字段在多个文件中定义出不同含义。

## 变更验收

1. 明确路径、方法、鉴权、字段类型、必填与可空性。区分缺失、`null` 和空集合。写清分页起点、金额单位、时间格式及业务错误码。
2. 从 `openapi.yaml` 解析引用，检查所有目标文件、锚点和示例是否有效。区分 OpenAPI 规范版本 `openapi` 与本项目接口版本 `info.version`。
3. 同步修改 Java DTO、校验规则、前端 API 和类型。对新增枚举、删除字段和收紧校验评估现有调用方，必要时安排兼容期。
4. 用同一组示例核对实际 HTTP 状态码、响应体和页面行为。至少覆盖成功与输入错误，受保护接口补充未授权或越权场景。未连通真实服务时注明模拟范围。
5. 普通操作核对 JWT 本地验证和撤销窗口，敏感操作核对逐次内省、授权撤销及依赖不可用时的拒绝行为。
