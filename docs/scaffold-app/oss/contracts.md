# 文件与存储配置接口

[OpenAPI 3.1.1](../contracts/openapi.yaml) · [通用约定](../contracts/README.md) · [设计与原型](README.md) · [状态及事务](database.md)

**管理 API 前缀** `/api/scaffold-app/v1/oss`。OpenAPI 在 OSS 路径项上覆盖系统管理默认服务器前缀。下表路径均相对于 OSS 前缀，字段及响应以同一份 OpenAPI 为准。

## 公共约定

- 要求 Bearer 访问令牌、`scaffold-app.api`、逐次内省及 `@Guard`。受保护响应禁止缓存。任何 18 位 ID 都用十进制字符串，版本使用正整数字符串。时间返回 UTC ISO 8601。
- 文件操作需 `oss.file.read`，操作附加权限见下表。读取、引用和删除按 SELF 或 ALL 校验，每项权限都要覆盖目标。SELF 对应 uploader_id。上传人由当前身份确定，禁止客户端指定。存储配置限定 ADMIN 且具备 `oss.storage.read`，写入和连接测试另需 `oss.storage.write`。
- 所有写入和探测携带 `reason`，去空白后 1–200 字。JSON 请求禁止未声明属性。新增凭据两项必填，编辑时整组省略表示不变，空值或只传一项拒绝。凭据仅写入，响应无密钥字段。
- 详情读取和返回单个资源的写操作携带强 ETag，如 `"3"`。对已有目标的修改、删除及探测须原样提交 If-Match。列表操作先取目标详情。删除成功 204，其他成功 200。操作失败不自动重放。
- 列表按 ID 降序，引用按引用记录 ID 降序。limit 为 1–100，默认 8。首次不传 cursor，下一页传 nextCursor，末页省略。前端保存已访问页游标，变更筛选条件后回到首页。先在 SQL 内限定授权范围，再计数和分页。

## 文件管理

| 方法与相对路径 | 附加权限 | 请求和结果 |
| --- | --- | --- |
| GET `/files/options` | 无 | 默认项及可见文件所属存储，仅含 ID、名称、是否默认。空数组表示未配置 |
| GET `/files` | 无 | q、storageId、fileType、state、limit、cursor。返回 items、当前页签 total、忽略 state 的 counts 和可选 nextCursor |
| POST `/files` | `oss.file.upload` | multipart/form-data 单个 file、默认 storageId、reason。返回长期文件详情，不能指定对象名或任意目标桶 |
| GET `/files/{id}` | 无 | 文件详情、引用数、公共 URL 和 ETag。只有临时文件返回 expireAt |
| GET `/files/{id}/references` | `oss.file.reference` | limit、cursor。返回 moduleCode、businessType、businessId、fieldCode，不返回业务内容 |
| DELETE `/files/{id}` | `oss.file.delete` | If-Match 和 JSON 原因。存在引用或状态冲突时拒绝 |

管理端上传成功响应示例，使用虚构地址和标识符。

```json
{
  "id": "202612291430000001",
  "version": "2",
  "originalName": "背景.png",
  "storageId": "202612291200000001",
  "storageName": "图片存储",
  "objectKey": "2026/12/29/7f83b1657ff14fc5a8d6c932dc72c91a.png",
  "url": "http://assets.example.com/2026/12/29/7f83b1657ff14fc5a8d6c932dc72c91a.png",
  "extension": "png",
  "contentType": "image/png",
  "fileSize": 1283241,
  "fileType": "IMAGE",
  "state": "PERMANENT",
  "uploaderId": "202612291100000001",
  "uploaderName": "示例成员",
  "createdAt": "2026-12-29T14:30:00Z",
  "referenceCount": 0
}
```

公共直链无需身份凭据。预览、下载和复制直接使用 url，不暴露管理端令牌，不登记代理下载权限。清理视图沿用 `state=TEMPORARY` 查询。原型时间控制没有服务端接口。

## 存储配置

| 方法与相对路径 | 权限 | 请求和结果 |
| --- | --- | --- |
| GET `/storages` | 查询 | q、enabled、limit、cursor。返回配置页，包含 isDefault、fileCount 和 locationLocked |
| POST `/storages` | 维护 | 完整位置、名称、公共地址、凭据和原因。返回新配置 |
| GET `/storages/{id}` | 查询 | 读取配置详情及 ETag |
| PUT `/storages/{id}` | 维护 | 完整编辑表单，不能直接提交 enabled 或 isDefault |
| PUT `/storages/{id}/status` | 维护 | enabled、reason。默认配置禁止停用 |
| PUT `/storages/{id}/default` | 维护 | 路径为目标 ID，currentDefaultId 为原默认 ID。返回新默认配置 |
| DELETE `/storages/{id}` | 维护 | 传 reason，只删除无关联的非默认配置 |
| POST `/storages/test-connection` | 维护 | 提交完整新增草稿，临时使用请求凭据 |
| POST `/storages/{id}/test-connection` | 维护 | 只传 reason 测试当前配置，或传完整编辑草稿测试未保存内容。均需目标 If-Match |

探测成功返回 `{"success":true}`。失败使用统一错误体，不保存草稿、不回显厂商报文。测试已保存对象不修改版本。草稿名称、地址和位置锁定校验与保存一致。

**切换默认示例**　先获取目标配置详情，假设 ETag 为 `"3"`。以下请求在原默认项尚未变化且目标仍可用时才成功。

```http
PUT /api/scaffold-app/v1/oss/storages/202612291300000002/default HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json
If-Match: "3"

{"currentDefaultId":"202612291200000001","reason":"后续上传使用新存储"}
```

成功后重新获取列表和上传选项，旧配置版本也会变化。若其他管理员已经切换，提示刷新并重新确认。

## 错误与恢复

| HTTP | 条件 | 客户端处理 |
| --- | --- | --- |
| 400、413、415 | 非法字段或凭据不完整、文件过大、媒体类型不符 | 定位表单项或队列项，修正后再提交 |
| 401、403、404 | 登录失效、授权不足、记录不存在 | 清理会话、刷新授权或列表 |
| 409 | 名称冲突、未配置默认项、默认已变化、存在引用、配置位置锁定或前态冲突 | 核对原因和当前详情，禁止直接覆盖 |
| 412、428 | ETag 过期或缺少 If-Match | 重取详情并由用户重新确认 |
| 429、503 | 限流、认证依赖或存储服务不可用 | 展示 traceId。写入结果未知时先核对状态，禁止自动重放 |

错误体使用现有 Error，例如 `{"code":"STATE_CONFLICT","message":"文件仍被引用，无法删除","traceId":"example"}`。

## 业务模块内部契约

`module-oss-api` 提供暂存、按 ID 读取或批量读取、绑定、解绑、替换引用集合的本地门面。业务方提交当前操作者、文件 ID 和由后端确定的引用四元组，先验证业务对象及字段权限。暂存操作按当时默认配置写入，返回 TEMPORARY 文件及到期时间。首次绑定核对暂存归属，过期、处理中和删除中的文件拒绝绑定。变更引用与业务写入共享事务。浏览器没有任意指定引用关系或调用后台清理的管理接口。
