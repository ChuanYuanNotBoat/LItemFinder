# LItem Finder 安装说明（beta）

按客户端实例的 Minecraft 和加载器版本选择一个安装 JAR。

| 客户端环境 | 安装 JAR |
| --- | --- |
| Minecraft 1.20.1、Forge 47.4.0 至 47.x、Java 17 | `litemfinder-forge-1.20.1-<版本号>.jar` |
| Minecraft 1.21.1、NeoForge 21.1.248 或更高的 21.1 版本、Java 21 | `litemfinder-neoforge-1.21.1-<版本号>.jar` |

1. 正常退出游戏，将旧版 LItem Finder JAR 移出实例的 mods 目录并备份。
2. 将选好的安装 JAR 放入客户端 mods 目录，保持只有一个 LItem Finder JAR。
3. 重新启动游戏。按 O 或输入 /litemfinder gui 打开库存界面。

服务端无需安装。原有索引继续使用，无需清空。重新打开容器或瞄准支持的储物方块即可补充新格式信息。
NeoForge 上的精妙背包需要原模组先同步内容（打开或 Shift 悬停预览）。获取失败时保留上次观测。

物品/液体在同一页面切换下方列表，沿用同一套搜索与导航。液体行内展开数量和容量，地图直接
显示液体图标、体积并高亮相应容器，不经过独立液体页或来源页；随身液体不会生成世界停靠点。
没有导航提供者时，地图显示停靠点示意连接线。液体仅供查询定位，不执行自动取液。

体积单位：1000 mB = 1 B；1000 B = 1 kB；1000000 B = 1 MB。悬停查看精确 mB。

当前处于 beta 阶段。源码包保留构建脚本和 Gradle Wrapper。准备好构建所需的 Java 工具链后，
运行 `./gradlew release` 可重新构建两个安装 JAR。SHA256SUMS 可用于校验发布文件。
日常修复和功能开发不逐次发布，详见源码包中的 docs/release-policy.md。
