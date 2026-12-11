package com.novel.demo.data

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * 一家模型供应商：地址、协议、默认模型与可选专属密钥。
 *
 * [apiKey] 为 null 或空白时沿用设置里的全局密钥；填写后切换到这家供应商时优先使用它自己的密钥。
 */
@Serializable
data class Provider(
  val id: String = newProviderId(),
  val name: String = "",
  val baseUrl: String = "",
  val protocol: ApiProtocol = ApiProtocol.OPENAI,
  val model: String = "",
  val apiKey: String? = null,
) {
  /** 列表里显示的一行摘要 */
  val summary: String
    get() = listOf(baseUrl, model).filter { it.isNotBlank() }.joinToString(" · ")
}

/** 新建一条供应商时用的 id */
fun newProviderId(): String = "p-" + UUID.randomUUID().toString().take(8)

/** 新增或更新一条供应商：同 id 覆盖，其余保持原顺序 */
fun upsertProvider(providers: List<Provider>, provider: Provider): List<Provider> {
  val index = providers.indexOfFirst { it.id == provider.id }
  if (index < 0) {
    return providers + provider
  }
  return providers.toMutableList().also { it[index] = provider }
}

/** 删掉一条供应商；删的是当前正在用的那条时，返回的列表保持不变，由调用方决定怎么收尾 */
fun removeProvider(providers: List<Provider>, id: String): List<Provider> =
  providers.filterNot { it.id == id }

/** 当前正在用的那一条 */
fun activeProvider(providers: List<Provider>, id: String): Provider? =
  providers.firstOrNull { it.id == id }

/**
 * 把备份里的供应商列表套回本机，同时保住本机已有的密钥与本机独有的供应商。
 *
 * 备份里只有供应商的地址、协议与模型，没有密钥：同 id 的沿用本机那家自己的密钥，
 * 云端新出现的供应商密钥为空。列表顺序以备份为准，后面跟着备份里没有、只在本机有的那几家
 * ——恢复不删本机已有的东西，用户刚在本机加的供应商不会因为一次恢复而消失。
 */
fun mergeProvidersKeepingKeys(
  local: List<Provider>,
  cloud: List<ProviderSnapshot>,
): List<Provider> {
  val mine = local.associateBy { it.id }
  val merged = cloud.map { snapshot ->
    Provider(
      id = snapshot.id,
      name = snapshot.name,
      baseUrl = snapshot.baseUrl,
      protocol = ApiProtocol.from(snapshot.protocol),
      model = snapshot.model,
      apiKey = mine[snapshot.id]?.apiKey,
    )
  }
  val cloudIds = cloud.map { it.id }.toSet()
  return merged + local.filterNot { it.id in cloudIds }
}
