# 本地开发虚拟机环境核查记录

[AI 开发规范](../AGENTS.md) · [技术栈与固定版本](../TECH_STACK.md) · [微服务与后端结构](../BACKEND_STRUCTURE.md)

本文档记录宿主机访问本机虚拟机（`192.168.99.100`）上基础组件的实测运行状态、访问地址、用户名、鉴权验证结果及联调注意事项，供后续认证中心与各业务系统开发联调查阅。

> **配置说明**　遵循 [AGENTS.md](../AGENTS.md)“本地配置直填原则”，本地开发阶段各服务的服务器地址、端口、库名、用户名、密码均直接填写在对应服务的配置文件（如 `application.yaml`）中，不走环境变量占位符。本文档当前记录虚拟机各组件地址、端口、用户名与鉴权状态；若本地配置文件尚缺具体密码，请直接从 1Panel 面板对照填入对应服务的 `application.yaml`。

> 最近核查时间：2026-12-26（已暂停 Elasticsearch、已启动 MinIO）

## 1. 虚拟机主机概况

| 项目 | 实测信息 |
| --- | --- |
| 主机地址 | `192.168.99.100`（宿主机 Ping 与各服务端口直连互通） |
| SSH 登录账号 | `root`（端口 `22`，密码由本机维护，不入库） |
| 操作系统 | `Ubuntu 24.04.4 LTS`（Kernel `5.4.0-216-generic`） |
| 内存 / 磁盘 | 内存 `5.8 GiB`（停 ES、启 MinIO 后可用约 `2.8 GiB`，Swap `3.8 GiB`）；根分区 `59G`（已用 `33G`，剩余 `24G`） |
| 运维与 CI | `Docker 28.1.1` + `1Panel`（管理端口 `28804`）；`Jenkins` 运行中（端口 `8080`） |

## 2. 组件核查清单与实测结果

| 组件 | 容器名 | 宿主机访问地址 / 端口 | 当前状态 | 实测版本 | 规划版本 | 用户名与密码（本地开发直填） | 凭据维护来源 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **MySQL** | `1Panel-mysql-FftZ` | `192.168.99.100:3306` | 运行中（握手通过） | `8.0.42` | `8.4.13.1` | 用户名 `root` / 密码 `123456`（`root@%`、`mysql_native_password`，允许远程）；**实测认证通过** | 容器环境变量 `MYSQL_ROOT_PASSWORD` / 1Panel 数据库面板 |
| **Redis** | `1Panel-redis-uhL6` | `192.168.99.100:6379` | 运行中（RESP 可达） | `8.10.2` | `8.12.2` | 无独立用户名（默认用户） / 密码 `123456`（已开启 `--requirepass`）；**实测 `AUTH` + `PING` 返回 `PONG`** | 容器启动参数 `--requirepass` / 1Panel Redis 面板 |
| **Nacos** | `1Panel-nacos-LgnX-standalone` | HTTP/控制台：`http://192.168.99.100:8848/nacos`<br>gRPC：`192.168.99.100:9848` | 运行中（HTTP 200） | `2.5.1`（单机） | `3.3.1` | 用户名 `nacos` / 密码 `nacos`（已开启鉴权 `auth_enabled=true`）；**实测 `/nacos/v1/auth/login` 返回 HTTP 200** | 1Panel Nacos 面板 / Nacos 内置用户管理 |
| **MinIO** | `1Panel-minio-qTNa` | S3 API：`http://192.168.99.100:9000`<br>Console：`http://192.168.99.100:9001` | 运行中（`live`/`ready`/Console 均 HTTP 200） | `RELEASE.2025-04-08T15-41-24Z` | 私有 S3 兼容存储 | 用户名 `minio_admin`，已配置根密码 | 容器环境变量 `MINIO_ROOT_PASSWORD` / 1Panel MinIO 面板 |
| **Elasticsearch** | `1Panel-elasticsearch-lsAH` | `192.168.99.100:9200` | **已暂停（Exited）** | `9.5.5` | 按需扩展 | 当前暂不使用，已暂停释放约 600MB 内存 | 1Panel 容器面板 |

## 3. 现有库、命名空间与存储桶现状

- **MySQL 已有逻辑库**：`auth_db`、`blog_db`（**内含 14 张旧表，禁止与本项目混用**）、`oauth2_center`、`user_db`、`myproject`、`project_cloud`、`ruoyi-vue-pro`、`ry-vue`。
  - **初始化注意**：本项目认证中心与 Blog 分别使用独立新建的空库（如 `blog`），建库语句必须显式声明 `CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci`（因服务端默认字符集为 `utf8mb3`、`time_zone=SYSTEM`、`ngram_token_size=2`）。
- **Nacos 已有命名空间**：`public`（默认）、`local`、`test`。
  - 联调 Blog 时可直接使用 `local` 或新建 `dev` 命名空间，并在 `BLOG_GROUP` 下分别维护 `blog-gateway.yaml` 与 `blog-server.yaml`。
- **MinIO 已有存储桶**：`/data` 下已存在 `blog`、`my-bucket`。
  - **安全注意**：联调 Blog 素材库前须在 MinIO 控制台确认 `blog` 桶为**私有访问策略（禁止匿名公共读）**，并为 Blog 后端创建专用 Access Key / Secret Key（或先在本地受控环境使用最小权限凭据）。

## 4. 本地开发配置直填参考

按 [AGENTS.md](../AGENTS.md) 规范，各服务的本地 `application.yaml` 直接填写以下实际配置（不走环境变量占位符）：

```yaml
# ===== 统一认证中心 (auth-center，不接入 Nacos) =====
spring:
  datasource:
    url: jdbc:mysql://192.168.99.100:3306/auth_center?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8
    username: root
    password: "123456"
  data:
    redis:
      host: 192.168.99.100
      port: 6379
      username: ""
      password: "123456"

# ===== 业务系统（如 Blog）共用基础组件 =====
# MySQL:  192.168.99.100:3306  root / 123456（各业务系统使用独立库名）
# Redis:  192.168.99.100:6379  密码 123456
# Nacos:  192.168.99.100:8848  nacos / nacos（namespace: local，group: <SYSTEM>_GROUP）
# MinIO:  http://192.168.99.100:9000  minio_admin / <1Panel MinIO 面板密码>
```

## 5. 联调前重点注意事项

1. **Nacos 2.5.1 与客户端版本兼容**：虚拟机实测为 Nacos `2.5.1`（开启鉴权），低于 `TECH_STACK.md` 规划的 `3.3.1`。首次联调 `blog-gateway` / `blog-server` 时需重点实测 `nacos-client 3.0.3` 对 Nacos `2.5.1` 的注册、心跳与配置拉取兼容性；如存在不兼容，需明确选择升级虚拟机 Nacos 或固定客户端适配版本。
2. **MySQL 字符集与 UTC 时区**：连接串务必携带 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8`，避免受服务端默认 `utf8mb3` 和 `SYSTEM` 时区影响。
3. **非本机环境凭据加固**：当前本地开发虚拟机中 Nacos 使用默认口令、MySQL 仅配置了 `root@%`；后续若迁移至共享测试/生产环境，须为各系统创建最小权限独立数据库账号与随机强密码。
