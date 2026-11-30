# MCP 与本地资产登记

Loading 所用图标由用户明确指定本地参考工程并授权迁移；其他页面的设计资源按项目约定提供。下列资源没有可用的 MCP 节点信息。

| MCP 原名 | fileKey/nodeId | Android 规范化名 | 实际本地文件 | 类型/状态与来源核对 |
|---|---|---|---|---|
| PlayTV 应用图标 | 不适用 | playtv_app_icon | app/src/main/res/drawable/playtv_app_icon.xml | 按用户要求原创的应用图标，VectorDrawable |
| page_loading_toast | 未知 | page_loading_toast | app/src/main/res/drawable/page_loading_toast.xml | VectorDrawable；本地参考工程迁移，加载旋转图标 |
| checkbox_circle_filled | 未知 | checkbox_circle_filled | app/src/main/res/drawable/checkbox_circle_filled.xml | VectorDrawable；本地参考工程迁移，成功状态 |
| warning_filled | 未知 | warning_filled | app/src/main/res/drawable/warning_filled.xml | VectorDrawable；本地参考工程迁移，失败状态 |
| icon_nav_search_nor | 未知 | icon_nav_search_nor | app/src/debug/res/drawable-nodpi/icon_nav_search_nor.png | PNG；用户要求还原的本地参考搜索图标，普通态 |
| icon_nav_search_foc | 未知 | icon_nav_search_foc | app/src/debug/res/drawable-nodpi/icon_nav_search_foc.png | PNG；用户要求还原的本地参考搜索图标，获焦态及搜索页标题 |
| icon_btn_clean_foc | 未知 | icon_btn_clean_foc | app/src/debug/res/drawable-nodpi/icon_btn_clean_foc.png | PNG；用户要求还原的本地参考清空图标 |
| icon_btn_delete_foc | 未知 | icon_btn_delete_foc | app/src/debug/res/drawable-nodpi/icon_btn_delete_foc.png | PNG；用户要求还原的本地参考删除图标 |

没有名称或来源不能编造；规范化、同名冲突及缺失停止规则只在项目约定维护。资产登记不是下载指令，也不代表未提供的文件已经存在。
| 来源磁盘图标 | 不适用 | icon_source_disk | app/src/debug/res/drawable/icon_source_disk.xml | 按用户要求原创的来源卡片磁盘图标，白色 VectorDrawable（2026-11-28） |
| 桌面快捷入口：分享码图标 | 不适用 | icon_home_share_code | app/src/debug/res/drawable/icon_home_share_code.xml | 按用户要求原创，来自已确认的 GenTV 桌面效果稿（2026-11-30 授权入库）；白色线条 VectorDrawable，由 HomeCardArt 放大绘制 |
| 桌面快捷入口：播放记录图标 | 不适用 | icon_home_history | app/src/debug/res/drawable/icon_home_history.xml | 同上，带回转箭头的时钟 |
| 桌面快捷入口：搜索图标 | 不适用 | icon_home_search | app/src/debug/res/drawable/icon_home_search.xml | 同上，放大镜 |
