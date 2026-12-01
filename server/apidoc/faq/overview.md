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
| POST | /batch | 文字问题批量创建/核对，items（1~5条）、可选 verifyOnlyIds |
| PUT | /:id | 同创建字段，另加 expectedUpdatedAt |
| PATCH | /:id/visible | {visible,expectedUpdatedAt} |
| DELETE | /:id | JSON body: {expectedUpdatedAt} |
| POST | /images/upload-token | {faqId,fileName,mimeType,fileSize} → 七牛固定对象凭证、fileId |
| POST | /images/complete | {faqId,fileId,bucket,key,hash} → {fileId,url} |
| POST | /images/discard | {faqId,fileIds} → {accepted:true} |

更新、显隐及删除使用 updatedAt 乐观锁，版本不一致409。FAQ 写入/图片引用同步在同一数据库事务完成。删除问题为实体删除，图片物理清理异步处理。


## 批量添加与 Markdown 导入

Admin 常见问题页新增「批量添加」（最多5条）及「文件导入」（单个 UTF-8 .md 文件，最大5 MiB，最多99个候选块，包含异常块）。两种模式共用文字问题编辑弹窗，支持标题、HTML 正文、排序、显隐、实时安全预览、移除和失败重试；原单条文字/图文编辑不变。文件只在浏览器本地解析，不上传原文件、不直接写入数据库。

模板：

~~~markdown
---

## 1. 问题标题？

```html
<p>问题正文。</p>
```

---

## 2. 另一个问题？

```html
<p>另一段正文。</p>
```

---
~~~

每个问题必须由独占行的 --- 包围，内部只有一个「## 正整数. 标题」和一个完整的 html 代码围栏；--- 为保留边界（正文需要分隔线时使用 <hr>）。允许空白行、UTF-8 BOM、CRLF。异常块不解析，显示块编号、行号与原因；合法块可编辑后保存，重复编号/标题只提示，不按标题覆盖。导入标题去掉序号，排序默认使用序号，默认显示。

`POST /api/admin/faqs/batch` 请求 body：

```json
{
  "items": [
    {
      "id": "ca1d33a3-7568-4385-aabd-a3c40fb7edb8",
      "title": "问题标题？",
      "type": "text",
      "answerHtml": "<p>正文。</p>",
      "content": null,
      "visible": true,
      "sortOrder": 1
    }
  ],
  "verifyOnlyIds": []
}
```

- 每批1~5条、明文 JSON 最大512 KiB；沿用 Admin JWT、AES-GCM、标准响应。非法批次结构、非法/重复 UUID、非法待确认标识整批拒绝（400），体积超限413。批内字段/内容错误逐条处理。仅文字新建，仍执行 normalizeFaq / HTML 清洗、单项体积限制与独立事务。
- 标准成功响应 data 为 {total,succeeded,failed,results}，每条为 {id,index,status:"created"|"already_saved",updatedAt} 或 {id,index,status:"failed",code,message}；HTTP 200 只代表处理批次完成，可能部分失败。相同 UUID 与规范化内容相同则幂等成功，不更新记录；不同内容409，不覆盖。
- 结果不明确时保留原 UUID/内容，重试将对应 UUID 放入 verifyOnlyIds，仅查询核对、不执行创建；未找到记录返回单项404，管理员确认后才可再次提交创建。避免自动恢复可能已删除的记录。
- Admin 串行分批（≤5条且满足字节预算），保留成功项、失败项修改后重试，结果待确认项锁定编辑；全局错误/网络异常暂停，当前标签页按安装实例暂存草稿，可在重新登录后恢复。关闭标签页或禁用浏览器存储时不保证草稿保留。请求超时45秒。
- 无数据库 Schema、H5 API、PM/Yixi 或图片权限变更。详见 FAQ 现有内容限制；测试覆盖 SQLite 部分成功、幂等、待确认核对以及前端解析、切批和草稿恢复。

## 内容与图片限制

标题1~200字符。文字 HTML 最多10000字符；图文1~50块、存储 JSON ≤512KiB。图片 alt≤200字符；只允许 JPG/JPEG/PNG/WebP，单张≤10MB，实际 MIME/大小/hash 与七牛 stat 一致且 imageInfo 校验通过（单边≤8192、总像素≤3200万）。HTML 由 sanitize-html 清洗，htmlparser2 解析文本节点；禁止脚本、事件、嵌入图片、危险链接，外链仅绝对 HTTPS。Admin 与 H5 逐节点渲染，不执行原始 HTML。

图片 key 为 pisamusic/faqs/{faqId}/{uuid}.{ext}，归属记录在 owner_snapshot_json，usage_type=faq-image。先预占 pending 再返回 insertOnly 上传凭证；确认后 uploaded。新增引用仅允许所属问题，隐藏保留引用，文件管理禁止删除被引用的图片。未保存草稿、失败上传、取消和解绑对象进入回收流程；未引用已确认草稿保留24小时，已撤销/过期上传对象等待 token 到期及5分钟宽限。定时任务每30分钟处理最多50项，事务锁及 lease 防止并发保存/删除，七牛失败退避重试；维护模式暂停并等待清理结束。文件记录保留 deleted 状态。七牛 public-image 是公开存储，隐藏问题不撤销已知图片直链。

## 发布与授权

先完成 Server v21 升级与 Admin 发布，再构建 H5。Admin 的 Server 接口 Manifest 自动枚举两条 FAQ 业务接口，页面 Manifest v2 的 docs 声明公共导航与两条 FAQ 请求。正式 HTTPS 业务域名保存后，进入「业务页面 → 常见问题 → 查看接口 → 一键放开」；检查代理总开关与域名开关已启用。无自动授权、无通配符放开。Admin H5 iframe 使用模拟数据，不发真实 FAQ 业务请求；FAQ 管理编辑/预览展示真实内容。

## 验证范围

新增定向测试覆盖安全 HTML、分页搜索、隐藏过滤、接口清单、SQLite 图片引用事务与回收 lease。真实 MySQL 5.7、七牛直传及 PM/Yixi 真机联调仍需在测试环境验收；不要对生产数据执行破坏性测试。
