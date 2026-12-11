package com.novel.demo.plugin

import com.novel.demo.data.Character
import com.novel.demo.data.Organ
import com.novel.demo.data.Project

/**
 * 绑定范围：被绑定的角色。
 *
 * 宿主按插件文件里的声明算出来，交给约束核对用：
 * 声明了绑定的插件，只允许改被绑定角色；没绑定的一律驳回。
 */
data class BindingScope(
  /** 被绑定的角色 id */
  val ids: Set<String> = emptySet(),
  /** 项目里所有角色的 id 到名字：驳回改动时要说得出是谁 */
  val names: Map<String, String> = emptyMap(),
) {
  /** 这个角色是不是被绑定了 */
  fun contains(id: String): Boolean = ids.contains(id)

  /** 角色名；没绑定上的就显示 id */
  fun label(id: String): String = names[id] ?: id
}

/**
 * 插件的绑定关系：算被绑定的角色、算插件面板上显示什么。
 *
 * 绑定由插件文件声明，宿主来算：
 * - tag：角色身上带这个标签就算被绑定；
 * - character：直接写人物名或人物 id；
 * - all：全部人物。
 *
 * 插件没有声明绑定时，它不算绑定任何人（老插件靠脚本自己挑人）；
 * 但运行日志里仍然看得到它实际改动了谁。
 */
object PluginBindings {

  /** 被绑定的角色（按项目里的顺序，同一个角色只留一次） */
  fun boundCharacters(project: Project, spec: PluginSpec): List<Character> {
    if (spec.bindings.isEmpty()) {
      return emptyList()
    }
    val byId = project.characters.associateBy { it.id }
    val picked = LinkedHashMap<String, Character>()
    spec.bindings.forEach { binding ->
      val value = binding.value.trim()
      when (binding.type) {
        PluginBindingTypes.TAG -> {
          if (value.isNotEmpty()) {
            project.characters.filter { character ->
              character.tags.any { tag -> tag == value }
            }.forEach { picked[it.id] = it }
          }
        }
        PluginBindingTypes.CHARACTER -> {
          if (value.isNotEmpty()) {
            val hit = byId[value] ?: project.characters.firstOrNull { it.name == value }
            if (hit != null) picked[hit.id] = hit
          }
        }
        PluginBindingTypes.ALL -> project.characters.forEach { picked[it.id] = it }
      }
    }
    return picked.values.toList()
  }

  /** 被绑定的角色名 */
  fun boundNames(project: Project, spec: PluginSpec): List<String> =
    boundCharacters(project, spec).map { it.name }.filter { it.isNotBlank() }

  /** 绑定范围：给约束核对用 */
  fun scopeOf(project: Project, spec: PluginSpec): BindingScope {
    val characters = boundCharacters(project, spec)
    return BindingScope(
      ids = characters.map { it.id }.toSet(),
      names = project.characters.associate { it.id to it.name },
    )
  }

  /** 插件面板上的一行：一个被绑定的角色，加上这个插件在它身上留下的内容 */
  data class PanelRow(
    val characterId: String,
    val characterName: String,
    /** 角色身份：面板标题旁边显示 */
    val role: String = "",
    /** 字段名到文字值 */
    val fields: Map<String, String>,
    /** 器官条目：界面上一个个摆出来，不用挤成一长串 */
    val organs: List<PanelOrgan> = emptyList(),
  )

  /** 面板上的一个器官条目 */
  data class PanelOrgan(
    val name: String,
    /** 插件写的原始状态 */
    val status: String,
    /** 拆开后的状态：数值、描述与键值对 */
    val parsed: PluginStatus,
  )

  /** 面板上的每一行 */
  fun panelRows(project: Project, spec: PluginSpec, panel: PluginPanel): List<PanelRow> =
    boundCharacters(project, spec).map { character ->
      val wanted = wantedFields(panel)
      // 面板没要「器官」这一项，就一条器官都不摆：面板只显示自己声明的字段
      val organs = if (wanted.contains("organs")) organsOf(character, panel) else emptyList()
      PanelRow(
        characterId = character.id,
        characterName = character.name,
        role = character.role,
        fields = fieldsOf(character, wanted, organs),
        organs = organs.map { organ ->
          PanelOrgan(name = organ.name, status = organ.status, parsed = parsePluginStatus(organ.status))
        },
      )
    }

  /** 面板要显示哪些字段：声明了就只显示那几项，没声明就全显示 */
  private fun wantedFields(panel: PluginPanel): List<String> =
    panel.fields.filter { it.isNotBlank() }.ifEmpty { PANEL_FIELDS }

  /**
   * 面板上某个角色的字段内容。
   *
   * 面板声明了 fields 就只显示那几项；声明了 items 就只留插件自己那几条
   * （器官 id 或名字）——别的插件写在同一个人身上的东西不会混进来。
   */
  private fun fieldsOf(character: Character, wanted: List<String>, organs: List<Organ>): Map<String, String> {
    val all = linkedMapOf(
      "role" to character.role,
      "summary" to character.summary,
      "organs" to organs.joinToString("；") { "${it.name}：${it.status.ifEmpty { "（未描述）" }}" },
      "tags" to character.tags.joinToString("、"),
    )
    val out = LinkedHashMap<String, String>()
    wanted.forEach { key ->
      val value = all[key] ?: return@forEach
      if (value.isNotBlank()) out[key] = value
    }
    return out
  }

  /** 器官：面板挑了 items 就只留自己那几项 */
  private fun organsOf(character: Character, panel: PluginPanel): List<Organ> =
    character.organs.filter { organ ->
      panel.items.isEmpty() || panel.items.any { it == organ.id || it == organ.name }
    }

  /**
   * 这一轮实际改动了哪些角色：脚本返回的条目和改动前逐条比对。
   *
   * 只认人物面板的条目——别的面板（身体、日期）里的条目不挂在具体角色名下。
   */
  fun affectedCharacters(
    project: Project,
    before: List<PluginEntry>,
    after: List<PluginEntry>,
  ): List<String> {
    val byId = project.characters.associateBy { it.id }
    val beforeById = before.associateBy { entry -> entry["id"]?.toString().orEmpty() }
    return after.mapNotNull { entry ->
      val id = entry["id"]?.toString().orEmpty()
      if (id.isEmpty() || beforeById[id] == entry) null else byId[id]?.name
    }.distinct()
  }

  /** 面板内容写成几行：插件给人物的词条 */
  fun panelLines(project: Project, spec: PluginSpec, panel: PluginPanel): List<String> =
    panelRows(project, spec, panel).map { row ->
      val text = row.fields.entries.joinToString("；") { (key, value) -> "$key：$value" }
      "- ${row.characterName}：$text"
    }

  /** 字段名在界面上用中文说 */
  fun fieldLabel(field: String): String = when (field) {
    "role" -> "身份"
    "summary" -> "总体"
    "organs" -> "器官"
    "tags" -> "标签"
    else -> field
  }

  /** 面板能显示的字段 */
  val PANEL_FIELDS = listOf("role", "summary", "organs", "tags")

  /**
   * 一个角色身上归插件管的东西。
   *
   * 插件写下的器官与绑定标签是插件自己的账本：周期第几天、随机种子、抽到的那套参数
   * 都记在里面。大模型改人物词条时把这些冲掉，插件就会以为第一次见面，重新抽一轮参数，
   * 数值也会跟着回到最初的样子。所以模型改写时这些地方要绕开。
   */
  data class Ownership(
    /** 插件自己写的器官：器官 id 或名字 */
    val organKeys: Set<String> = emptySet(),
    /** 插件绑定靠的标签 */
    val tags: Set<String> = emptySet(),
  ) {
    /** 这个器官是不是插件自己写的 */
    fun protects(id: String, name: String): Boolean =
      organKeys.any { it.equals(id, ignoreCase = true) || it.equals(name, ignoreCase = true) }

    companion object {
      val EMPTY = Ownership()
    }
  }

  /**
   * 每个角色身上归插件管的字段：角色 id 到归属。
   *
   * 只算启用中的插件，也只算真正绑到这个角色身上的插件——
   * 没绑定的角色身上同名器官是模型自己写的，模型照常改。
   */
  fun ownershipOf(project: Project): Map<String, Ownership> {
    val out = LinkedHashMap<String, Ownership>()
    project.plugins.filter { it.enabled }.forEach { spec ->
      val bound = boundCharacters(project, spec)
      if (bound.isEmpty()) {
        return@forEach
      }
      val organKeys = LinkedHashSet<String>()
      spec.panels.forEach { panel ->
        panel.items.forEach { item -> item.trim().takeIf { it.isNotEmpty() }?.let { organKeys += it } }
      }
      val tags = LinkedHashSet<String>()
      spec.bindings
        .filter { it.type == PluginBindingTypes.TAG }
        .forEach { binding -> binding.value.trim().takeIf { it.isNotEmpty() }?.let { tags += it } }
      bound.forEach { character ->
        val old = out[character.id] ?: Ownership.EMPTY
        out[character.id] = Ownership(old.organKeys + organKeys, old.tags + tags)
      }
    }
    return out
  }

  /**
   * 身体面板上归插件管的器官。
   *
   * 身体不挂在具体角色名下，归属按插件自己声明的条目算。
   */
  fun bodyOwnershipOf(project: Project): Set<String> =
    project.plugins
      .filter { it.enabled && it.targets.contains(PluginPanels.BODY) }
      .flatMap { spec -> spec.panels.flatMap { panel -> panel.items } }
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .toSet()

  /**
   * 插件在人物身上留下的词条对应哪几个面板。
   *
   * 插件自己声明了面板就用它声明的；没声明就用它声明可改的字段凑一个出来——
   * 反正插件写进去的东西就那几个字段。
   */
  fun panelsOf(spec: PluginSpec): List<PluginPanel> {
    if (spec.panels.isNotEmpty()) {
      return spec.panels
    }
    val fields = spec.constraints.editableFields.filter { it in PANEL_FIELDS }
    if (fields.isEmpty()) {
      return emptyList()
    }
    return listOf(PluginPanel(id = spec.id, title = spec.name, fields = fields))
  }
}
