package com.novel.demo.plugin

/**
 * 导入的插件文件与项目里已有的插件怎么合。
 *
 * 同名就是同一个插件的新版本：就地换掉它的脚本与声明，
 * 但 id、启用状态与运行记录都留着——用户不必把插件删了再装一遍，
 * 也不用重新打开它。
 *
 * 不同名的才是新插件，照旧加进来（默认不启用）。
 */
object PluginUpdate {

  /** 合完的结果，顺带说明这次是「更新了旧的」还是「加了新的」 */
  data class Merged(
    val plugins: List<PluginSpec>,
    /** true 表示替换掉了项目里同名的那个插件 */
    val replaced: Boolean,
  )

  /** 把 [spec] 合进 [plugins] */
  fun merge(plugins: List<PluginSpec>, spec: PluginSpec): Merged {
    val index = plugins.indexOfFirst { it.name == spec.name }
    if (index < 0) {
      return Merged(plugins = plugins + spec, replaced = false)
    }
    val old = plugins[index]
    // id、启用状态、创建时间、版本号都跟旧的一样：换的是内容，不是这个插件本身
    // 「模型问答」的开关也是用户的决定，替换文件不该把它关掉
    val updated = spec.copy(
      id = old.id,
      enabled = old.enabled,
      askEnabled = old.askEnabled,
      createdAt = old.createdAt,
      version = old.version,
    )
    val list = plugins.toMutableList()
    list[index] = updated
    return Merged(plugins = list, replaced = true)
  }
}
