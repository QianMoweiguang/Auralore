package com.novel.demo.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 拓扑图的数据模型与布局算法。
 *
 * 画图、点选、连线这些交互放在 GraphEdit.kt，这里只管一件事：把节点摆得好看。
 */

/** 节点类型：人物用胶囊，环境用方角 */
enum class GraphNodeKind { CHARACTER, ENVIRONMENT }

data class GraphNode(val id: String, val label: String, val kind: GraphNodeKind)

data class GraphEdge(
  val from: String,
  val to: String,
  val label: String = "",
  /** 连线自己的身份：点选、断线、改描述都靠它 */
  val id: String = "$from->$to:$label",
)

/** 节点占位（dp）：布局按这个矩形把节点错开，保证文字永远看得清、彼此不压 */
internal const val GRAPH_NODE_WIDTH = 148f
internal const val GRAPH_NODE_HEIGHT = 40f
/** 节点之间至少留这么宽的空隙（dp） */
internal const val GRAPH_NODE_GAP = 12f

/** 布局里一个节点实际占多大（像素） */
internal data class GraphNodeSize(val width: Float, val height: Float)

/** 布局结果：节点坐标 + 每个节点最终用的尺寸（放不下时会整体缩小） */
internal data class GraphLayoutResult(
  val positions: Map<String, Offset>,
  val sizes: Map<String, GraphNodeSize>,
)

// ---------- 布局参数 ----------
/** 力学松弛的轮数 */
private const val LAYOUT_ITERATIONS = 280
/** 松弛结束后再单独把压住的节点推开多少轮 */
private const val LAYOUT_SEPARATION_PASSES = 120
/** 节点互相推开的力度 */
private const val LAYOUT_REPULSION = 150000f
/** 连线把两端拉近的力度 */
private const val LAYOUT_SPRING = 0.05f
/** 往重心靠拢的力度 */
private const val LAYOUT_GRAVITY = 0.008f
/** 一轮最多挪多远，避免一步跳太远 */
private const val LAYOUT_MAX_STEP = 22f
/** 连线的理想长度 = 两个节点半宽之和 + 间隙，再乘这个系数 */
private const val LAYOUT_IDEAL_LENGTH = 2.0f
/** 把节点拉回原来那一层的力度 */
private const val LAYOUT_HOME_PULL = 0.06f
/** 放不下时最多整体缩小几轮 */
private const val LAYOUT_FIT_STEPS = 5
/** 每轮缩小到原来的多少 */
private const val LAYOUT_FIT_RATIO = 0.88f
/** 推开节点时多留一点点，免得浮点误差把「刚好挨着」算成「压住」 */
private const val LAYOUT_SEPARATION_EPS = 0.5f
/** 网格排布时同样留一点余量 */
private const val LAYOUT_GRID_EPS = 1f
/** 上下各留这么一点（像素），别让最上面和最下面那一行贴着边被裁 */
private const val LAYOUT_EDGE_MARGIN = 8f

/**
 * 拓扑图布局：分层 + 重心排序 + 斥力松弛 + 逐对分离。
 *
 * 步骤：
 * 1. 每个连通块拿度数最大的节点当枢纽，从枢纽往外一层层铺开（枢纽都在第 0 层）；
 * 2. 同一层里按上一层邻居的平均横坐标排序，连线交叉会少很多；
 * 3. 节点互相推开、被连线拉近、轻微向心，最后拉回原来那一层；
 * 4. 还是压在一起的，成对推开；实在摆不下就整整齐齐排成网格；
 * 5. 整体居中，并且保证每个节点都留在画布里。
 *
 * 全程不用随机数，同一组数据永远得到同一张图。
 *
 * @param nodeIds 参与布局的节点 id，顺序即默认顺序
 * @param edges 连线；只有两端都在 nodeIds 里的才生效
 * @param width 可用宽度（像素）
 * @param height 可用高度（像素）
 * @param nodeWidth 每个节点占的宽度（像素）
 * @param nodeHeight 每个节点占的高度（像素）
 * @param gap 节点之间至少留的空隙（像素）
 * @return 每个节点的中心点坐标
 */
internal fun layoutGraph(
  nodeIds: List<String>,
  edges: List<GraphEdge>,
  width: Float,
  height: Float,
  nodeWidth: Float = GRAPH_NODE_WIDTH,
  nodeHeight: Float = GRAPH_NODE_HEIGHT,
  gap: Float = GRAPH_NODE_GAP,
): Map<String, Offset> {
  if (nodeIds.isEmpty()) {
    return emptyMap()
  }
  val sizes = nodeIds.associateWith { GraphNodeSize(nodeWidth, nodeHeight) }
  return layoutCore(nodeIds, edges, width, height, sizes, gap)
}

/**
 * 节点大小不一样时的布局：先按给的大小摆，摆不下就整体缩一点重排，
 * 保证节点之间始终留得出空隙。返回的 sizes 就是最后真正用的尺寸。
 *
 * @param nodeIds 参与布局的节点 id
 * @param edges 连线；只有两端都在 nodeIds 里的才生效
 * @param baseSizes 每个节点希望占多大（像素）
 * @param width 可用宽度（像素）
 * @param height 可用高度（像素）
 * @param gap 节点之间至少留的空隙（像素）
 * @return 节点坐标与最终尺寸
 */
internal fun layoutGraphFitted(
  nodeIds: List<String>,
  edges: List<GraphEdge>,
  baseSizes: Map<String, GraphNodeSize>,
  width: Float,
  height: Float,
  gap: Float = GRAPH_NODE_GAP,
): GraphLayoutResult {
  if (nodeIds.isEmpty()) {
    return GraphLayoutResult(emptyMap(), emptyMap())
  }
  var scale = 1f
  var result = GraphLayoutResult(emptyMap(), emptyMap())
  repeat(LAYOUT_FIT_STEPS) {
    val sizes = nodeIds.associateWith { id ->
      val base = baseSizes[id] ?: GraphNodeSize(GRAPH_NODE_WIDTH, GRAPH_NODE_HEIGHT)
      GraphNodeSize(base.width * scale, base.height * scale)
    }
    val positions = layoutCore(nodeIds, edges, width, height, sizes, gap)
    result = GraphLayoutResult(positions, sizes)
    if (!hasOverlap(positions, sizes, gap) && fitsInArea(positions, sizes, width, height)) {
      return result
    }
    scale *= LAYOUT_FIT_RATIO
  }
  return result
}

/** 布局本体：分层 → 排序 → 松弛 → 分离 → 兜底 → 居中 */
private fun layoutCore(
  nodeIds: List<String>,
  edges: List<GraphEdge>,
  width: Float,
  height: Float,
  sizes: Map<String, GraphNodeSize>,
  gap: Float,
): Map<String, Offset> {
  val count = nodeIds.size
  if (count == 0) {
    return emptyMap()
  }
  if (count == 1) {
    return mapOf(nodeIds.first() to Offset(width / 2f, height / 2f))
  }

  val index = nodeIds.withIndex().associate { it.value to it.index }
  val halfWidth = FloatArray(count) { (sizes[nodeIds[it]]?.width ?: GRAPH_NODE_WIDTH) / 2f }
  val halfHeight = FloatArray(count) { (sizes[nodeIds[it]]?.height ?: GRAPH_NODE_HEIGHT) / 2f }

  val links = mutableListOf<IntArray>()
  val degree = IntArray(count)
  val adjacency = List(count) { mutableListOf<Int>() }
  edges.forEach { edge ->
    val a = index[edge.from] ?: return@forEach
    val b = index[edge.to] ?: return@forEach
    if (a == b) {
      return@forEach
    }
    links += intArrayOf(a, b)
    degree[a] += 1
    degree[b] += 1
    adjacency[a] += b
    adjacency[b] += a
  }

  // 1) 分层：每个连通块拿度数最大的节点当枢纽，枢纽统一放第 0 层
  val visited = BooleanArray(count)
  val hubs = mutableListOf<Int>()
  for (start in 0 until count) {
    if (visited[start]) {
      continue
    }
    val component = mutableListOf<Int>()
    val queue = ArrayDeque<Int>()
    queue.addLast(start)
    visited[start] = true
    while (queue.isNotEmpty()) {
      val current = queue.removeFirst()
      component += current
      adjacency[current].forEach { next ->
        if (!visited[next]) {
          visited[next] = true
          queue.addLast(next)
        }
      }
    }
    hubs += component.maxWithOrNull(compareBy({ degree[it] }, { -it })) ?: start
  }

  val layer = IntArray(count) { -1 }
  hubs.forEach { hub ->
    if (layer[hub] >= 0) {
      return@forEach
    }
    layer[hub] = 0
    val queue = ArrayDeque<Int>()
    queue.addLast(hub)
    while (queue.isNotEmpty()) {
      val current = queue.removeFirst()
      adjacency[current].forEach { next ->
        if (layer[next] < 0) {
          layer[next] = layer[current] + 1
          queue.addLast(next)
        }
      }
    }
  }

  // 2) 层内排序：按上一层邻居的平均横坐标（重心）排，少交叉
  val layers = sortedMapOf<Int, MutableList<Int>>()
  for (i in 0 until count) {
    layers.getOrPut(layer[i]) { mutableListOf() } += i
  }

  // 3) 摆一个整齐的初始位置：一层一行，一行放不下就折行
  val posX = FloatArray(count)
  val posY = FloatArray(count)
  val placedX = FloatArray(count) { Float.NaN }
  var rowY = 0f
  layers.keys.forEach { level ->
    val members = layers.getValue(level)
    val ordered = if (level == 0) {
      members.sorted()
    } else {
      members.sortedWith(
        compareBy<Int>(
          { node -> barycenter(node, level, placedX, adjacency, layer) },
          { node -> node },
        ),
      )
    }
    val rows = mutableListOf<List<Int>>()
    var row = mutableListOf<Int>()
    var rowWidth = 0f
    ordered.forEach { node ->
      val nodeWidth = halfWidth[node] * 2f
      val add = if (row.isEmpty()) nodeWidth else nodeWidth + gap
      if (row.isNotEmpty() && rowWidth + add > width) {
        rows += row
        row = mutableListOf(node)
        rowWidth = nodeWidth
      } else {
        row += node
        rowWidth += add
      }
    }
    if (row.isNotEmpty()) {
      rows += row
    }
    rows.forEach { line ->
      var rowHeight = 0f
      var total = 0f
      line.forEach { node ->
        val nodeHeight = halfHeight[node] * 2f
        if (nodeHeight > rowHeight) {
          rowHeight = nodeHeight
        }
        total += halfWidth[node] * 2f
      }
      total += gap * (line.size - 1)
      var x = (width - total) / 2f
      line.forEach { node ->
        posX[node] = x + halfWidth[node]
        posY[node] = rowY + rowHeight / 2f
        placedX[node] = posX[node]
        x += halfWidth[node] * 2f + gap
      }
      rowY += rowHeight + gap
    }
  }

  // 4) 力学松弛：互推 + 拉近 + 向心 + 拉回原来的层
  val homeY = FloatArray(count) { posY[it] }
  var centerX = 0f
  var centerY = 0f
  for (i in 0 until count) {
    centerX += posX[i]
    centerY += posY[i]
  }
  centerX /= count
  centerY /= count

  repeat(LAYOUT_ITERATIONS) { step ->
    val forceX = FloatArray(count)
    val forceY = FloatArray(count)
    for (i in 0 until count) {
      for (j in i + 1 until count) {
        val dx = posX[j] - posX[i]
        val dy = posY[j] - posY[i]
        val distance = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        val push = LAYOUT_REPULSION / (distance * distance)
        val ux = dx / distance
        val uy = dy / distance
        forceX[i] -= ux * push
        forceY[i] -= uy * push
        forceX[j] += ux * push
        forceY[j] += uy * push
      }
    }
    links.forEach { link ->
      val a = link[0]
      val b = link[1]
      val dx = posX[b] - posX[a]
      val dy = posY[b] - posY[a]
      val distance = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
      val ideal = (halfWidth[a] + halfWidth[b] + gap) * LAYOUT_IDEAL_LENGTH
      val pull = (distance - ideal) * LAYOUT_SPRING
      val ux = dx / distance
      val uy = dy / distance
      forceX[a] += ux * pull
      forceY[a] += uy * pull
      forceX[b] -= ux * pull
      forceY[b] -= uy * pull
    }
    val damping = 1f - step.toFloat() / LAYOUT_ITERATIONS * 0.6f
    for (i in 0 until count) {
      val pushX = (forceX[i] - (posX[i] - centerX) * LAYOUT_GRAVITY) * damping
      val pushY = (
        forceY[i] - (posY[i] - centerY) * LAYOUT_GRAVITY + (homeY[i] - posY[i]) * LAYOUT_HOME_PULL
        ) * damping
      posX[i] += pushX.coerceIn(-LAYOUT_MAX_STEP, LAYOUT_MAX_STEP)
      posY[i] += pushY.coerceIn(-LAYOUT_MAX_STEP, LAYOUT_MAX_STEP)
    }
    separate(posX, posY, halfWidth, halfHeight, gap, width, height)
  }
  repeat(LAYOUT_SEPARATION_PASSES) {
    separate(posX, posY, halfWidth, halfHeight, gap, width, height)
  }

  // 5) 还有压在一起的，就整整齐齐排成网格
  if (hasOverlap(posX, posY, halfWidth, halfHeight, gap)) {
    gridFallback(posX, posY, halfWidth, halfHeight, gap, width, height)
  }

  // 6) 整体摆正：尽量居中，但不越界
  centerContent(posX, posY, halfWidth, halfHeight, width, height)

  val result = LinkedHashMap<String, Offset>(count)
  nodeIds.forEachIndexed { i, id -> result[id] = Offset(posX[i], posY[i]) }
  return result
}

/** 节点在上一层邻居的平均横坐标：没有上层邻居就当 0 */
private fun barycenter(
  node: Int,
  level: Int,
  placedX: FloatArray,
  adjacency: List<List<Int>>,
  layer: IntArray,
): Float {
  var sum = 0f
  var hits = 0
  adjacency[node].forEach { previous ->
    if (layer[previous] == level - 1 && !placedX[previous].isNaN()) {
      sum += placedX[previous]
      hits++
    }
  }
  return if (hits == 0) 0f else sum / hits
}

/** 把压在一起的节点成对推开，重叠少的方向优先，推不动的就换一个方向 */
private fun separate(
  posX: FloatArray,
  posY: FloatArray,
  halfWidth: FloatArray,
  halfHeight: FloatArray,
  gap: Float,
  width: Float,
  height: Float,
) {
  val count = posX.size
  for (i in 0 until count) {
    for (j in i + 1 until count) {
      val dx = posX[j] - posX[i]
      val dy = posY[j] - posY[i]
      val needX = halfWidth[i] + halfWidth[j] + gap
      val needY = halfHeight[i] + halfHeight[j] + gap
      val overlapX = needX - abs(dx)
      val overlapY = needY - abs(dy)
      if (overlapX <= 0f || overlapY <= 0f) {
        continue
      }
      val shiftX = (overlapX + LAYOUT_SEPARATION_EPS) / 2f * if (dx >= 0f) 1f else -1f
      val shiftY = (overlapY + LAYOUT_SEPARATION_EPS) / 2f * if (dy >= 0f) 1f else -1f
      val canX = (posX[i] - shiftX) >= halfWidth[i] && (posX[j] + shiftX) <= width - halfWidth[j]
      val canY = (posY[i] - shiftY) >= halfHeight[i] && (posY[j] + shiftY) <= height - halfHeight[j]
      val useX = if (canX && canY) overlapX <= overlapY else canX
      if (useX) {
        posX[i] -= shiftX
        posX[j] += shiftX
      } else {
        posY[i] -= shiftY
        posY[j] += shiftY
      }
    }
  }
  for (i in 0 until count) {
    posX[i] = posX[i].coerceIn(halfWidth[i], width - halfWidth[i])
    posY[i] = posY[i].coerceIn(halfHeight[i], height - halfHeight[i])
  }
}

/** 还有节点压在一起时的兜底：排成网格 */
private fun gridFallback(
  posX: FloatArray,
  posY: FloatArray,
  halfWidth: FloatArray,
  halfHeight: FloatArray,
  gap: Float,
  width: Float,
  height: Float,
) {
  val count = posX.size
  var widest = 0f
  var tallest = 0f
  for (i in 0 until count) {
    if (halfWidth[i] * 2f > widest) {
      widest = halfWidth[i] * 2f
    }
    if (halfHeight[i] * 2f > tallest) {
      tallest = halfHeight[i] * 2f
    }
  }
  val cellWidth = widest + gap + LAYOUT_GRID_EPS
  val cellHeight = tallest + gap + LAYOUT_GRID_EPS
  val columns = max(1, ((width + gap) / cellWidth).toInt())
  val rows = ceil(count.toFloat() / columns).toInt()
  val contentWidth = (columns - 1) * cellWidth + widest
  val contentHeight = (rows - 1) * cellHeight + tallest
  val left = (width - contentWidth) / 2f
  val top = max(0f, (height - contentHeight) / 2f)
  val order = (0 until count).sortedWith(compareBy({ posY[it] }, { posX[it] }))
  order.forEachIndexed { slot, node ->
    val column = slot % columns
    val row = slot / columns
    posX[node] = left + column * cellWidth + halfWidth[node]
    posY[node] = top + row * cellHeight + halfHeight[node]
  }
}

/** 整体居中，同时保证每个节点都留在画布里 */
private fun centerContent(
  posX: FloatArray,
  posY: FloatArray,
  halfWidth: FloatArray,
  halfHeight: FloatArray,
  width: Float,
  height: Float,
) {
  val count = posX.size
  var minX = Float.MAX_VALUE
  var maxX = -Float.MAX_VALUE
  var minY = Float.MAX_VALUE
  var maxY = -Float.MAX_VALUE
  for (i in 0 until count) {
    minX = min(minX, posX[i] - halfWidth[i])
    maxX = max(maxX, posX[i] + halfWidth[i])
    minY = min(minY, posY[i] - halfHeight[i])
    maxY = max(maxY, posY[i] + halfHeight[i])
  }
  var shiftX = (width - (minX + maxX)) / 2f
  var shiftY = (height - (minY + maxY)) / 2f
  var lower = -1e9f
  var upper = 1e9f
  for (i in 0 until count) {
    lower = max(lower, halfWidth[i] - posX[i])
    upper = min(upper, width - halfWidth[i] - posX[i])
  }
  shiftX = max(lower, min(upper, shiftX))
  lower = -1e9f
  upper = 1e9f
  for (i in 0 until count) {
    lower = max(lower, halfHeight[i] - posY[i])
    upper = min(upper, height - halfHeight[i] - posY[i])
  }
  shiftY = max(lower, min(upper, shiftY))
  for (i in 0 until count) {
    posX[i] += shiftX
    posY[i] += shiftY
  }
}

/** 任意两个节点在横竖任一方向上都要隔开一个节点加间隙，绝不能互相压住 */
private fun hasOverlap(
  posX: FloatArray,
  posY: FloatArray,
  halfWidth: FloatArray,
  halfHeight: FloatArray,
  gap: Float,
): Boolean {
  val count = posX.size
  for (i in 0 until count) {
    for (j in i + 1 until count) {
      val needX = halfWidth[i] + halfWidth[j] + gap
      val needY = halfHeight[i] + halfHeight[j] + gap
      if (abs(posX[j] - posX[i]) < needX && abs(posY[j] - posY[i]) < needY) {
        return true
      }
    }
  }
  return false
}

/** 布局好之后再看一眼：还有没有压在一起的 */
private fun hasOverlap(
  positions: Map<String, Offset>,
  sizes: Map<String, GraphNodeSize>,
  gap: Float,
): Boolean {
  val ids = positions.keys.toList()
  for (i in ids.indices) {
    for (j in i + 1 until ids.size) {
      val a = sizes[ids[i]] ?: continue
      val b = sizes[ids[j]] ?: continue
      val dx = abs(positions.getValue(ids[i]).x - positions.getValue(ids[j]).x)
      val dy = abs(positions.getValue(ids[i]).y - positions.getValue(ids[j]).y)
      if (dx < (a.width + b.width) / 2f + gap && dy < (a.height + b.height) / 2f + gap) {
        return true
      }
    }
  }
  return false
}

/** 每个节点是不是都完整地留在画布里 */
private fun fitsInArea(
  positions: Map<String, Offset>,
  sizes: Map<String, GraphNodeSize>,
  width: Float,
  height: Float,
): Boolean {
  for ((id, position) in positions) {
    val size = sizes[id] ?: return false
    val halfWidth = size.width / 2f
    val halfHeight = size.height / 2f
    if (position.x < halfWidth - 1f || position.x > width - halfWidth + 1f) {
      return false
    }
    // 竖直方向留出一点余量：贴到边上的那一行会被裁掉半条边框，看着像被切了
    if (position.y < halfHeight + LAYOUT_EDGE_MARGIN || position.y > height - halfHeight - LAYOUT_EDGE_MARGIN) {
      return false
    }
  }
  return true
}

/**
 * 只读的拓扑图入口，保留下来是为了不影响已有调用方。
 *
 * 新的交互（点连线选中、连线、断线、改描述）在 GraphEdit.kt 的 EditableGraphView 里。
 */
@Composable
fun GraphView(
  nodes: List<GraphNode>,
  edges: List<GraphEdge>,
  selectedId: String?,
  onSelect: (String) -> Unit,
  directed: Boolean = false,
  modifier: Modifier = Modifier,
) {
  EditableGraphView(
    nodes = nodes,
    edges = edges,
    selectedNodeId = selectedId,
    onSelectNode = onSelect,
    directed = directed,
    modifier = modifier,
  )
}
