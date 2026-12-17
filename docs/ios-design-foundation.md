# iOS 界面设计基础

## 页面盘点

页面清单来自 `frontend/src/router.ts`。`/` 重定向到 `/items`，不单独计算页面。

| 路由 | 页面 | 文件 |
| --- | --- | --- |
| `/items` | 失物招领 | `pages/ItemFeedPage.vue` |
| `/map` | 校园地图 | `pages/CampusMapPage.vue` |
| `/notices` | 寻物公告列表 | `features/matching/LostNoticeFeedPage.vue` |
| `/notices/:id` | 寻物公告详情 | `features/matching/LostNoticeDetailPage.vue` |
| `/items/:id` | 拾获物详情 | `pages/ItemDetailPage.vue` |
| `/items/:id/claim` | 认领申请 | `features/claims/ClaimApplyPage.vue` |
| `/items/new` | 发布拾获物 | `pages/ItemFormPage.vue` |
| `/items/:id/edit` | 编辑拾获物 | `pages/ItemFormPage.vue` |
| `/login` | 登录 | `pages/AuthPage.vue` |
| `/register` | 注册 | `pages/AuthPage.vue` |
| `/me` | 个人中心 | `pages/ProfilePage.vue` |
| `/me/items` | 我的拾获物 | `pages/MyItemsPage.vue` |
| `/me/comments` | 我的评论 | `pages/MyCommentsPage.vue` |
| `/me/conversations` | 我的留言 | `pages/ConversationsPage.vue` |
| `/me/conversations/:id` | 留言会话 | `pages/ConversationPage.vue` |
| `/me/reports` | 我的寻物登记 | `features/matching/LostReportsPage.vue` |
| `/me/reports/new` | 登记寻物 | `features/matching/LostReportFormPage.vue` |
| `/me/reports/:id` | 寻物登记详情 | `features/matching/LostReportDetailPage.vue` |
| `/me/reports/:id/edit` | 编辑寻物登记 | `features/matching/LostReportFormPage.vue` |
| `/me/items/:id/candidates` | 拾获物匹配候选 | `features/matching/ItemMatchesPage.vue` |
| `/me/claims` | 我的认领 | `features/claims/ClaimListPage.vue` |
| `/me/claims/:id` | 认领详情 | `features/claims/ClaimDetailPage.vue` |
| `/me/items/:id/claims` | 拾获物认领列表 | `features/claims/ClaimListPage.vue` |
| 未匹配路由 | 页面未找到 | `pages/SectionPage.vue` |

## 布局

- `App.vue` 为全部路由提供品牌顶栏、主内容区、导航、登录恢复状态和助手容器。
- 宽度小于 1150px 使用底部标签栏，1150px 起使用浅色左侧导航，保留助手侧栏原有断点。导航项目与路由保持不变。
- `AssistantPanel.vue` 在窄屏使用浮层、宽屏使用侧栏。路由页面内部原有的表单、地图、详情和消息布局留待逐页改造。

## 原有共享组件

| 模块 | 组件 |
| --- | --- |
| 全局 | `PageBack`, `ListLoading`, `SocialAvatar`, `ItemTile`, `ItemStatus`, `ItemPhoto`, `ItemComments` |
| 物品浏览 | `CampusAreaFilter`, `AmapCampusMap`, `CampusPointPicker`, `ItemPreviewDialog`, `ItemTagWall` |
| 匹配及寻物 | `CandidateList`, `LostNoticeManager` |
| 留言 | `MessageComposer` |
| 助手 | `AssistantPanel`, `AssistantMarkdown`, `AssistantBusinessCard` |

## 设计变量与公共组件

所有共享变量定义在 `frontend/src/css/ios.css`，Quasar 的语义色同步于 `quasar.variables.scss`。背景 `#F2F2F7`、卡片 `#FFFFFF`、文字 `#1C1C1E`、次要文字 `#6E6E73`、强调 `#007AFF`、成功 `#34C759`、警告 `#FF9500`、危险 `#FF3B30`。字号使用 34、22、17、15、13px，间距按 8px 及 4px 的倍数。图标统一采用 Material Symbols Outlined，细线字重 300。

| 设计组件 | 使用方式 |
| --- | --- |
| 页面大标题 | `IosPageHeading`，传入 `title`、可选 `description` |
| 毛玻璃顶栏 | `site-header` 或 `.ios-glass-bar` |
| 分组列表 | `IosGroup` 配合 `q-item` 或普通列表行 |
| 卡片 | `q-card flat class="ios-card"` |
| 按钮 | `q-btn`，使用 `primary`、`negative` 等语义色 |
| 输入框 | `q-input outlined`，原生输入框使用 `.ios-input` |
| 分段控件 | `IosSegmented`，传入 `options` 与 `v-model` |
| 底部弹层 | `IosBottomSheet`，传入 `label` 与 `v-model`，已有 `q-dialog position="bottom"` 也使用统一圆角 |
| 空状态 | `IosEmptyState`，传入 `description` 与可选 `title`、`icon`、`error` |
| 骨架屏 | `ListLoading`，传入 `label` 与可选 `rows` |

本轮使用 `/items` 验证这些公共样式，保持现有搜索、地点筛选、认领状态、挂签墙、列表、详情预览与分页行为。其他路由不进行单独页面设计。全局主题变更会自然同步到其他使用 Quasar 的页面。
