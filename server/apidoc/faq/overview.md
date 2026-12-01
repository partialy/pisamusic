# 常见问题（FAQ）

Admin：运营与增长 → 发布与内容 → 常见问题；H5 入口 `/h5/#/docs`，图文详情 `/docs/:id`。PM/Yixi 复用 [H5 宿主 API 代理](../config/h5ApiProxy.md)，不新增原生接口。Schema v21 新增 `faq_items`（SQLite/MySQL 5.7），图片复用 `file_records`。

## 公开接口

两条接口经 BusinessApiRegistry 登记为 auth=none（无需 User/Device Token），仍遵循现有系统加密协议。仅可读取 visible=1，响应 Cache-Control: no-store。

| Method | 路径 | 参数/返回 |
| --- | --- | --- |
| GET | /api/v1/biss/faq/list | offset（默认0）、limit（默认/最大20）、keyword（最多100字符）；标准 data={list,total,offset,limit,hasMore} |
| GET | /api/v1/biss/faq/detail | id（小写 UUID）；完整问题详情 |

列表单项包含 id/title/type/answerHtml/sortOrder/updatedAt。type=text 返回清洗后的 HTML，article 的 answerHtml 为空串。搜索标题和服务端派生的 plain_text（包含图文正文与图片说明）；按字面处理 %/_，按 sort_order ASC, updated_at DESC, id ASC 稳定排序。详情包含 id/title/type/answerHtml/content/updatedAt，text 的 content=null；article 为 {schemaVersion:1,blocks:[...]}。

块结构：
- {type:"html",html:"清洗后的 HTML"}
- {type:"image",fileId:"UUID",alt:"说明",url:"HTTPS 公开图片地址"}

URL 仅下发时动态水合，不落库。未知、隐藏 ID 返回404；非法参数400；异常超限413。公开列表每项最多40KiB，详情最多768KiB，明文完整响应最大1MiB，留足宿主2MiB wire 加密开销。

## Admin 接口（JWT + 现有 AES-GCM）

| Method | 路径（前缀 /api/admin/faqs） | 参数/说明 |
| --- | --- | --- |
| GET | / | offset/limit（最大100）、keyword、type=all/text/article、visible=all/true/false；列表含 summary/visible/createdAt/updatedAt |
| GET | /:id | 完整编辑内容与水合图片 |
| POST | / | 创建，body: id,title,type,answerHtml,content,visible,sortOrder |
| PUT | /:id | 同创建字段，另加 expectedUpdatedAt |
| PATCH | /:id/visible | {visible,expectedUpdatedAt} |
| DELETE | /:id | JSON body: {expectedUpdatedAt} |
| POST | /images/upload-token | {faqId,fileName,mimeType,fileSize} → 七牛固定对象凭证、fileId |
| POST | /images/complete | {faqId,fileId,bucket,key,hash} → {fileId,url} |
| POST | /images/discard | {faqId,fileIds} → {accepted:true} |

更新、显隐及删除使用 updatedAt 乐观锁，版本不一致409。FAQ 写入/图片引用同步在同一数据库事务完成。删除问题为实体删除，图片物理清理异步处理。

## 内容与图片限制

标题1~200字符。文字 HTML 最多10000字符；图文1~50块、存储 JSON ≤512KiB。图片 alt≤200字符；只允许 JPG/JPEG/PNG/WebP，单张≤10MB，实际 MIME/大小/hash 与七牛 stat 一致且 imageInfo 校验通过（单边≤8192、总像素≤3200万）。HTML 由 sanitize-html 清洗，htmlparser2 解析文本节点；禁止脚本、事件、嵌入图片、危险链接，外链仅绝对 HTTPS。Admin 与 H5 逐节点渲染，不执行原始 HTML。

图片 key 为 pisamusic/faqs/{faqId}/{uuid}.{ext}，归属记录在 owner_snapshot_json，usage_type=faq-image。先预占 pending 再返回 insertOnly 上传凭证；确认后 uploaded。新增引用仅允许所属问题，隐藏保留引用，文件管理禁止删除被引用的图片。未保存草稿、失败上传、取消和解绑对象进入回收流程；未引用已确认草稿保留24小时，已撤销/过期上传对象等待 token 到期及5分钟宽限。定时任务每30分钟处理最多50项，事务锁及 lease 防止并发保存/删除，七牛失败退避重试；维护模式暂停并等待清理结束。文件记录保留 deleted 状态。七牛 public-image 是公开存储，隐藏问题不撤销已知图片直链。

## 发布与授权

先完成 Server v21 升级与 Admin 发布，再构建 H5。Admin 的 Server 接口 Manifest 自动枚举两条 FAQ 业务接口，页面 Manifest v2 的 docs 声明公共导航与两条 FAQ 请求。正式 HTTPS 业务域名保存后，进入「业务页面 → 常见问题 → 查看接口 → 一键放开」；检查代理总开关与域名开关已启用。无自动授权、无通配符放开。Admin H5 iframe 使用模拟数据，不发真实 FAQ 业务请求；FAQ 管理编辑/预览展示真实内容。

## 验证范围

新增定向测试覆盖安全 HTML、分页搜索、隐藏过滤、接口清单、SQLite 图片引用事务与回收 lease。真实 MySQL 5.7、七牛直传及 PM/Yixi 真机联调仍需在测试环境验收；不要对生产数据执行破坏性测试。
