# Admin 控件尺寸与表单排版一致性盘点

> 基准页：`src/pages/system/SystemFeedbackFormPage.tsx`（反馈表单配置）
> 范围：`server/admin/src` 全部 `.tsx`
> 性质：只读盘点，未改动任何代码。行号以盘点时文件内容为准。

## 一、基准标准（从参考页提取）

| 维度 | 参考页写法 | 实际取值 |
| --- | --- | --- |
| 表单输入控件 | `size="large"` | 40px（`controlHeightLG`） |
| 表单按钮 | 默认（不写 size） | 32px（`controlHeight`） |
| 纯文字工具按钮 | `type="text" size="small"` | 24px（参考页「重新读取」） |
| 卡片容器 | `<Card bordered={false} className={adminCardClasses}>` | 圆角 16、无边框、统一内边距 |
| 卡片头保存 | `SystemSectionCard` + `type="primary" icon={<SaveOutlined />}` + dirty/同步 Tag | — |
| 区块间距 | `space-y-8` | 32px |
| 字段栅格 | `grid grid-cols-1 gap-5 sm:grid-cols-3` | 20px 间距、三列 |
| 字段 label | `mb-1.5 block text-xs font-semibold text-slate-700` | 12px/600 |
| 辅助说明 | `mt-1.5 block text-[11px] text-slate-400` | 11px |
| 区块小标题 | `text-sm font-bold text-slate-800` | 14px/700 |

## 二、核心结论

1. **`size="large"` 在全仓仅 6 处，且全部位于参考页**（186/194/202/233/249/266）。其余 `size="large"` 均为 `<Space size="large">`，与控件无关。
2. 因此真实差距不是「个别页面输入框偏小」，而是**参考页是唯一采用 40px 控件的一页，全站其余表单统一停留在 32px（中间尺寸）**。这是全站量级偏差，不是零星问题。
3. 全仓 `size="small"` 共 268 处，其中 **约 95% 属合规小尺寸**：表格行内编辑、操作列 `type="link"` 图标按钮、`Table/Descriptions size="small"`、`Progress`、`Tag`、`Badge`、`Segmented`、紧凑工具栏。真正落在「用户填写表单区」的小尺寸控件只有 **6 处**，其中 3 处属可保留的紧凑浮层。
4. `adminCardClasses` 与 `size="small"` 叠加导致双内边距的有 **5 处**（4 处需处理）。
5. 弹窗宽度已全部收敛到 `MODAL_WIDTH`（26 处，零硬编码），这一项无需改动。

## 三、P0：表单填写区的小尺寸（必须对齐）

| # | 文件 | 行号 | 控件 | 所在语义 | 建议 |
| --- | --- | --- | --- | --- | --- |
| 1 | `components/businessPages/BusinessPageLinkPicker.tsx` | 41 | `buttonSize` 默认值 `"small"` | 组件默认值，被两处表单复用为「从业务页面选取」按钮 | 默认改 `"middle"`，需要小的调用处显式传 small |
| 2 | `components/announcements/AnnouncementDeliveryFields.tsx` | 219 | `BusinessPageLinkPicker`（未传 buttonSize） | 公告「前往地址」表单行 | 随 #1 修复后自动变 middle |
| 3 | `components/sidebarMenu/SidebarMenuItemModal.tsx` | 253 | `BusinessPageLinkPicker`（未传 buttonSize） | 侧栏入口「目标链接」表单行 | 随 #1 修复后自动变 middle |
| 4 | `components/businessPages/BusinessDomainReplaceModal.tsx` | 185 | `Switch size="small"` | 域名替换表单「仅替换 /h5/ 链接」开关 | 表单内 Switch 去掉 small |
| 5 | `components/businessPages/BusinessDomainReplaceModal.tsx` | 195 | `Switch size="small"` | 域名替换表单「同步保存新域名」开关 | 同上 |
| 6 | `pages/SidebarMenuManagementPage.tsx` | 447 | `Input size="small"` + `style={{ width: 200 }}` | 横栏区块列表每个区块头部行的「区块标题」输入 | 边界项：该行是列表块编辑头（同排有 Tag/Switch/图标按钮），可保留 small，也可单列为 middle，需确认 |

**边界保留（建议不动）**：`components/modals/CloudMusicBatchEditorStep.tsx` 162/186/209 三处 `Input/Select size="small"`，位于 `w-80` 批量填充 Popover 内，与 `Space.Compact` 内的「应用」按钮同排，属紧凑浮层，升尺寸会撑破浮层。

**按现有规范明确保留**：表格行内编辑控件统一 small 是 `AGENTS.md` 已定义规则，以下不算偏差 —— `checkin/CheckinConfigTab.tsx` 98/122/139/156/171、`musicSources/MusicQualityCatalogTable.tsx` 99、`tabs/EmailProviderEditor.tsx` 88、`tabs/ListeningLevelsTab.tsx` 233/252。

## 四、P1：配置表单整体缺 `size="large"`（最大批量，需决策）

### 按模块汇总

| 模块 | 待对齐控件数 | 说明 |
| --- | --- | --- |
| `src/pages/` | 52 | 含筛选栏与弹窗表单；`SystemFeedbackFormPage` 之外无一处 large |
| `src/components/tabs/` | 16 | 集中在 ContentTab（8）、RuntimeConfigTab（3）、EmailProviderEditor（3） |
| `src/components/modals/` | 52 | 弹窗表单全部 middle，0 处 large |
| `src/components/` 其余 | 44 | 集中在 AnnouncementEditor（11）、AnnouncementDeliveryFields（9）、TierPoliciesSection（5） |
| **合计** | **约 164** | 含约 10 处 `Switch`（无尺寸概念，实际需改约 154 个输入类控件） |

### 重点文件明细（Top 12）

| 文件 | 数量 | 具体位置（行号 → 控件 · 语义） |
| --- | --- | --- |
| `pages/RedemptionCodesPage.tsx` | 15 | 514/531/534/544/551/569/584/595/599 → 生成兑换码弹窗表单（批次名/数量/前缀/自定义码/总次数/奖励/档位/截止/备注）；620 → 改批次名称；665 → 结果只读文本域；363/374/452/463 → 批次与记录筛选栏 |
| `components/tabs/ContentTab.tsx` | 8 | 93/125 → 协议与隐私标题；157/168/179/190/202/214 → 关于我们（应用名/团队/官网文本/直达链接/简介/版权） |
| `components/modals/UpdateModal.tsx` | 10 | 146/155/173/183/203/218/394/413/423 → 版本号/发布时间/平台名/安装包大小/强制更新/开放下载/下载地址/官网地址/更新日志 |
| `components/ui/AnnouncementEditor.tsx` | 11 | 194/203/206/209/217/218/219/220/222 → 图片说明/高亮块/快捷颜色/动作类型/显示文本/复制内容/URL/打开方式/协议地址 |
| `components/announcements/AnnouncementDeliveryFields.tsx` | 9 | 70/84/103/119/137/180/200/209/238 → 平台/版本/指定版本/版本基线/确认等待/前往动作/目标页/前往地址/显示顶栏 |
| `components/modals/CloudMusicBatchEditorStep.tsx` | 7 | 434/446/458/469/487/502/637 → 主从分栏的歌名/歌手/专辑/时长/状态/状态备注/歌词 |
| `components/modals/CloudMusicEditModal.tsx` | 6 | 221/229/237/245/257/276 → 歌名/歌手/专辑/时长/业务状态/状态原因 |
| `components/modals/UserEditModal.tsx` | 6 | 124/135/149/162/169/179 → 用户名/邮箱/VIP 开关/等级/兜底/到期 |
| `components/songDownloads/TierPoliciesSection.tsx` | 5 | 50/156/171/229/237 → 四档配额/新注册赠送/单次批量上限/VIP 档位名/VIP 批量上限 |
| `pages/AppSharePage.tsx` | 5 | 110/111/121/122/123 → 应用名称/版本覆盖/描述/二维码链接/复制文案 |
| `pages/MusicSourcesPage.tsx` | 5 | 94/98 → 公共地址与旧代理；107/110/114 → 能力矩阵展开行的端点/覆盖地址/试运行文案 |
| `components/modals/NoticeModal.tsx` | 5 | 84/92/106/124/139 → 发布人/展示时间/确认按钮文案/启用/每次展示 |

其余分布：`AppShareRecordsPage` 6（筛选栏）、`SystemBootstrapPage` 4、`VipOperationsPage` 4、`EmailProviderEditor` 3、`RuntimeConfigTab` 3、`SidebarMenuItemModal` 4、`SidebarIconField` 3、`MusicCacheConfigCard` 3、`QuotaOverrideModal` 3、`DynamicConfigModal` 4、`DynamicConfigArrayFields` 4、`ChangePasswordModal` 3、`CloudMusicReviewModal` 3、`BusinessPagesPage` 2、`SystemDiscoverPage` 2、`SystemGatewayPage` 2、`DecryptToolPage` 2、`BusinessDomainReplaceModal` 2、`BuiltinItemEditModal` 2、`DeviceLockModal` 2，以及 `SystemAvailabilityPage`、`SystemEmailPage`、`MessagesPage`、`UserAssetsPage`、`DatabaseMigrationPage`、`EncryptionTab`、`EndpointDomainReplaceForm`、`PlainTextEditor`、`UserDownloadPermissionsTab`、`DirectMessageComposeModal`、`FeedbackDetailModal` 各 1 处。

## 五、P2：容器与排版规范偏差

### 5.1 卡片

| 问题 | 位置 |
| --- | --- |
| `adminCardClasses` 与 `size="small"` 叠加（双重内边距，视觉内缩） | `BusinessPagesPage.tsx` 295/379/544、`MusicCacheManagementPage.tsx` 68（`AppShareRecordsPage.tsx` 76 属指标卡网格，保留） |
| 未用 `bordered={false}` + `adminCardClasses` | `DatabaseMigrationPage.tsx` 5 张（209/222/261/281/318）、`MusicSourcesPage.tsx` 3 张（85/102/166）、`MusicCacheOverviewCard.tsx` 7 处（73/78/83/88/93/129/149）、`MusicCacheEntryCard.tsx` 163、`MusicQualityCatalogTable.tsx` 114、`SystemBootstrapPage.tsx` 94、`EmailProviderEditor.tsx` 133、`EndpointDomainReplaceForm.tsx` 83、`AnnouncementDeliveryFields.tsx` 66、`MusicCacheConfigCard.tsx` 39 |
| 全页无卡片容器 | `DashboardTab.tsx`（原生 div/button 拼装，95-150） |

### 5.2 间距与栅格

| 现象 | 位置 |
| --- | --- |
| 根容器 `space-y-4`（标准 8） | `SystemGatewayPage` 41、`SystemDiscoverPage` 36、`DecryptToolPage` 99、`AppSharePage` 100 |
| 根容器 `space-y-5`（标准 8） | `SystemEmailPage` 43、`SystemAvailabilityPage` 42、`SystemBootstrapPage` 65、`CheckinConfigTab` 184、`DatabaseMigrationPage`（根） |
| 字段栅格非 `gap-5 sm:grid-cols-3` | `SystemBootstrapPage` 66（`gap-4 sm:grid-cols-2`）、`ContentTab`（`gap-4 md:grid-cols-2`）、`CheckinConfigTab` 205（`gap-4 md:grid-cols-2`）、`AnnouncementDeliveryFields` 145（`gap-3 sm:grid-cols-2`）、`BusinessDomainReplaceModal` 147、`SidebarMenuItemModal` 159、`BuiltinItemEditModal` 101 |

### 5.3 字段标签与辅助说明（三套写法并存）

| 写法 | 位置 | 问题 |
| --- | --- | --- |
| `Form.Item` 默认 label（14px） | `RedemptionCodesPage` 11 处、`AppSharePage` 6 处、`CheckinConfigTab` 3 处、`SidebarMenuItemModal`、`BusinessDomainReplaceModal` | 与基准 12px/600 不一致 |
| 伪 label（`<span>` / `<div text-sm font-medium>`） | `RuntimeConfigTab` 350/368、`TierPoliciesSection` 36/49、`QuotaOverrideModal` 30/199/240/275、`UserDownloadPermissionsTab` 435/452、`PlainTextEditor` 19 | 字号/字重/间距不统一 |
| 手写 label 但类名偏差 | `AnnouncementDeliveryFields` 69/83/102/118/136/167/237（`mb-1` 缺 `text-slate-700`）、`SystemBootstrapPage` 113（`mb-1`）、`CloudMusicBatchEditorStep` 159/183/206（`text-[11px] text-slate-500`） | 与基准 `mb-1.5 text-xs font-semibold text-slate-700` 不一致 |
| 辅助说明字号/间距偏差 | `SystemEmailPage` 54（`mt-1`）、`AnnouncementDeliveryFields`（`mt-1 text-xs text-slate-500`）、`AppSharePage`（用 `Form.Item extra`） | 基准 `mt-1.5 text-[11px] text-slate-400` |

### 5.4 原生控件残留

- `DashboardTab.tsx` 95-150：时间范围切换与刷新按钮为原生 `<button>` + 内联 SVG。
- `sidebarMenu/SidebarIconField.tsx` 135：原生 `<input type="file" hidden>`。
- `UserEditModal.tsx` 114：手写 `pt-2 max-h-[calc(85vh-120px)]`，复制了 `MODAL_BODY_SCROLL_CLASS` 语义未引用常量。
- `AppSharePage.tsx` 118：原生 `<input type="file">`。

### 5.5 已合规项（无需改动）

- 弹窗宽度：25 个弹窗、26 处 `width` 全部走 `MODAL_WIDTH`。
- `MODAL_BODY_SCROLL_CLASS`：全部长内容弹窗已引用（仅 `DeviceLockModal`、`JsonExportModal`、`CloudMusicUploadModal`、`ReleasePublishQueueModal` 手写 `space-y-4 pt-2`）。
- 主表格 `size="middle" bordered` 与二级子表 / 弹窗内表格 `size="small"` 已基本统一。

## 六、建议执行顺序（待确认）

| 批次 | 内容 | 规模 | 风险 |
| --- | --- | --- | --- |
| B1 | P0 六处（Picker 默认值、域名替换 Switch、侧栏区块标题） | 6 处 / 3 文件 | 低 |
| B2 | 系统与安全配置页统一 large（availability/email/discover/gateway/bootstrap + 新增 feedback 基准） | 约 12 处 / 5 文件 | 低，同属 SystemSectionCard 体系 |
| B3 | 其余配置页表单升 large（Content/AppShare/MusicSources/Checkin/Tier/MusicCache/Announcement*） | 约 60 处 | 中，需逐页目视验收 |
| B4 | 弹窗表单升 large（Update/UserEdit/CloudMusic*/Notice/DynamicConfig*） | 约 52 处 | 中，弹窗内容高度会变，需检查滚动 |
| B5 | 容器与排版归一（Card 双内边距、间距、label 抽取公共组件） | 5 处卡片 + 约 30 处 label/间距 | 中，建议抽 `FormField` 组件后批量替换 |

## 七、待决策的关键分歧

1. **对齐方向**：把全站表单升到 40px（`large`，参考页现状），还是把参考页降回 32px（`middle`，全站现状）。前者改动约 154 个控件、视觉明显变松；后者只改 6 处、但 40px 的大输入框事实上被废弃。
2. **筛选工具栏是否跟随**：顶部筛选条（约 31 处）当前 32px，若也升 40px 会挤压横向空间，建议维持 32px。
3. **弹窗表单是否允许 32px**：弹窗高度受限，全部升 40px 可能导致 `UpdateModal`、`CloudMusicUploadModal` 等内容超屏，建议弹窗维持 `middle` 并在规范中显式豁免。
