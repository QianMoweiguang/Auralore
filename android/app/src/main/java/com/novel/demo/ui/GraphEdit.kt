package com.novel.demo.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 一条连线画出来之后的三个点：从节点边缘出发、弧线控制点、到节点边缘 */
private class GraphEdgeGeometry(
  val start: Offset,
  val control: Offset,
  val end: Offset,
)

/**
 * 节点占多大：连得越多字越大，一眼能看出谁是主角。
 *
 * 宽度不跟着变：面板只有这么宽，节点一宽就只剩一列，二十几个节点要拖着看。
 *
 * @param degree 这个节点连着的线有几条
 * @return 宽、高（dp）
 */
private fun graphNodeSizeDp(degree: Int): Pair<Float, Float> {
  val level = min(degree, 6)
  return GRAPH_NODE_WIDTH to GRAPH_NODE_HEIGHT * (1f + level * 0.02f)
}

/**
 * 沿 direction 走到节点边缘就停，别把线画进节点里、压住节点文字。
 *
 * @param center 节点中心
 * @param direction 走的方向
 * @param halfWidth 节点半宽（像素）
 * @param halfHeight 节点半高（像素）
 * @param padding 再往外让一点（像素）
 */
private fun trimToNodeEdge(
  center: Offset,
  direction: Offset,
  halfWidth: Float,
  halfHeight: Float,
  padding: Float,
): Offset {
  val length = direction.getDistance()
  if (length < 0.01f || halfWidth <= 0f || halfHeight <= 0f) {
    return center
  }
  val ux = direction.x / length
  val uy = direction.y / length
  val a = ux / halfWidth
  val b = uy / halfHeight
  val t = 1f / sqrt(a * a + b * b)
  return Offset(center.x + ux * (t + padding), center.y + uy * (t + padding))
}

/**
 * 可编辑的拓扑图：点节点选中、点连线选中，连线模式下先后点两个节点就连一条线。
 *
 * 连线画成微微弯的弧线，同一对节点之间的多条线会往两边分开，不再叠在一起；
 * 线在节点边缘就收住，不会压住节点文字；关系名贴在弧线中点，带底色，压在节点上时自动挪位置。
 */
@Composable
internal fun EditableGraphView(
  nodes: List<GraphNode>,
  edges: List<GraphEdge>,
  selectedNodeId: String?,
  onSelectNode: (String) -> Unit,
  selectedEdgeId: String? = null,
  onSelectEdge: (String) -> Unit = {},
  directed: Boolean = false,
  connectMode: Boolean = false,
  /** 连线模式下已经点好的第一个人物；由外面管，这样提示文字能放在图外面 */
  connectSource: String? = null,
  onConnectSourceChange: (String?) -> Unit = {},
  onConnect: (fromId: String, toId: String) -> Unit = { _, _ -> },
  modifier: Modifier = Modifier,
) {
  val s = LocalStrings.current
  val ids = remember(nodes) { nodes.map { it.id } }
  val density = LocalDensity.current
  val nodeGap = with(density) { GRAPH_NODE_GAP.dp.toPx() }
  var scale by remember(nodes, edges) { mutableStateOf(1f) }
  var offset by remember(nodes, edges) { mutableStateOf(Offset.Zero) }
  val lineColor = MaterialTheme.colorScheme.outline
  val activeLineColor = MaterialTheme.colorScheme.primary
  val fadedLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
  val labelBackground = MaterialTheme.colorScheme.surface

  // 每个节点连着几条线：线多的节点画大一点
  val degrees = remember(nodes, edges) {
    val counts = mutableMapOf<String, Int>()
    nodes.forEach { counts[it.id] = 0 }
    edges.forEach { edge ->
      counts[edge.from] = (counts[edge.from] ?: 0) + 1
      counts[edge.to] = (counts[edge.to] ?: 0) + 1
    }
    counts
  }
  val baseSizes = remember(nodes, edges, density) {
    nodes.associate { node ->
      val (width, height) = graphNodeSizeDp(degrees[node.id] ?: 0)
      node.id to GraphNodeSize(
        with(density) { width.dp.toPx() },
        with(density) { height.dp.toPx() },
      )
    }
  }

  val hasNodeSelection = !selectedNodeId.isNullOrEmpty()
  val hasEdgeSelection = !selectedEdgeId.isNullOrEmpty()
  val connectedNodes = remember(selectedNodeId, edges) {
    if (selectedNodeId.isNullOrEmpty()) {
      emptySet()
    } else {
      buildSet {
        add(selectedNodeId)
        edges.forEach { edge ->
          if (edge.from == selectedNodeId) add(edge.to)
          if (edge.to == selectedNodeId) add(edge.from)
        }
      }
    }
  }

  // 同一对节点之间的多条线：按出现顺序一左一右分开
  val curveSign = remember(edges) {
    val seen = mutableMapOf<String, Int>()
    edges.associate { edge ->
      val key = listOf(edge.from, edge.to).sorted().joinToString("|")
      val index = seen.getOrDefault(key, 0)
      seen[key] = index + 1
      edge.id to if (index == 0) 0f else if (index % 2 == 1) 1f else -1f
    }
  }

  BoxWithConstraints(modifier = modifier) {
    val viewWidth = with(density) { maxWidth.toPx() }
    val viewHeight = with(density) { maxHeight.toPx() }
    // 布局只在看得见的这块地方里摆节点：图再大也不会画到下面的操作条上，
    // 摆不下的部分可以拖动、缩放着看
    val areaWidth = viewWidth
    val areaHeight = viewHeight
    // 布局只跟着节点与连线重算，不跟着可视区域的大小重算：选中人物后下面会多出详情卡，
    // 可视区域变矮，节点位置不能跟着跳（真要重排，拖动、缩放照样能看全）
    val layout = remember(nodes, edges, density) {
      layoutGraphFitted(ids, edges, baseSizes, areaWidth, areaHeight, nodeGap)
    }
    val positions = layout.positions
    val sizes = layout.sizes

    LaunchedEffect(nodes, edges) {
      scale = 1f
      offset = Offset.Zero
    }

    val isTransformed = scale > 1.02f || offset.getDistance() > 12f
    val edgePadding = with(density) { 2.dp.toPx() }
    val maxBend = with(density) { 34.dp.toPx() }

    /** 一条连线的弧线：两端都收在节点边上 */
    fun geometryOf(edge: GraphEdge): GraphEdgeGeometry? {
      val from = positions[edge.from] ?: return null
      val to = positions[edge.to] ?: return null
      val fromSize = sizes[edge.from] ?: return null
      val toSize = sizes[edge.to] ?: return null
      val start = offset + from * scale
      val end = offset + to * scale
      val delta = end - start
      val length = delta.getDistance().coerceAtLeast(1f)
      val normal = Offset(-delta.y / length, delta.x / length)
      val sign = curveSign[edge.id] ?: 0f
      val bend = min(length * 0.14f, maxBend) * sign
      val middle = Offset((start.x + end.x) / 2f, (start.y + end.y) / 2f) + normal * bend
      val trimmedStart = trimToNodeEdge(
        start,
        middle - start,
        fromSize.width / 2f * scale,
        fromSize.height / 2f * scale,
        edgePadding,
      )
      val trimmedEnd = trimToNodeEdge(
        end,
        middle - end,
        toSize.width / 2f * scale,
        toSize.height / 2f * scale,
        edgePadding,
      )
      // 裁短之后按同样比例重算控制点，弧度不变
      val trimmedDelta = trimmedEnd - trimmedStart
      val trimmedLength = trimmedDelta.getDistance().coerceAtLeast(1f)
      val trimmedNormal = Offset(-trimmedDelta.y / trimmedLength, trimmedDelta.x / trimmedLength)
      val trimmedBend = min(trimmedLength * 0.14f, maxBend) * sign
      val control = Offset(
        (trimmedStart.x + trimmedEnd.x) / 2f,
        (trimmedStart.y + trimmedEnd.y) / 2f,
      ) + trimmedNormal * trimmedBend
      return GraphEdgeGeometry(trimmedStart, control, trimmedEnd)
    }

    fun pointOn(from: Offset, control: Offset, to: Offset, t: Float): Offset = Offset(
      (1f - t) * (1f - t) * from.x + 2f * (1f - t) * t * control.x + t * t * to.x,
      (1f - t) * (1f - t) * from.y + 2f * (1f - t) * t * control.y + t * t * to.y,
    )

    Box(
      modifier = Modifier
        .fillMaxSize()
        .clipToBounds()
        .pointerInput(nodes, edges, viewWidth, viewHeight, connectMode, connectSource) {
          awaitEachGesture {
            // 只认没被图上别的按钮吃掉的按压：点「重置视角」不该顺手把选中的人物也取消
            val down = awaitFirstDown(requireUnconsumed = true)
            var moved = false
            do {
              val event = awaitPointerEvent(PointerEventPass.Main)
              val pan = event.calculatePan()
              val zoom = event.calculateZoom()
              if (pan != Offset.Zero || zoom != 1f) {
                moved = true
                val nextScale = (scale * zoom).coerceIn(1f, 2.6f)
                val center = Offset(viewWidth / 2f, viewHeight / 2f)
                val anchor = (center - offset) / scale
                offset = center - anchor * nextScale + pan
                scale = nextScale
              }
              event.changes.forEach { change ->
                if (change.positionChanged()) {
                  change.consume()
                }
              }
            } while (event.changes.any { it.pressed })
            if (!moved) {
              val tap = down.position
              val hitNode = positions.entries
                .map { (id, position) -> id to (offset + position * scale - tap) }
                .filter { (id, delta) ->
                  val size = sizes[id]
                  val halfWidth = (size?.width ?: 0f) / 2f * scale + 8f
                  val halfHeight = (size?.height ?: 0f) / 2f * scale + 8f
                  abs(delta.x) <= halfWidth && abs(delta.y) <= halfHeight
                }
                .minByOrNull { it.second.getDistance() }
              if (hitNode != null) {
                val id = hitNode.first
                if (connectMode) {
                  val source = connectSource
                  when {
                    source == null -> {
                      onConnectSourceChange(id)
                      onSelectNode(id)
                    }
                    source == id -> onConnectSourceChange(null)
                    else -> {
                      onConnectSourceChange(null)
                      onConnect(source, id)
                    }
                  }
                } else {
                  onSelectNode(if (id == selectedNodeId) "" else id)
                  onSelectEdge("")
                }
              } else {
                // 连线模式下点空白：这次连线作废
                if (connectMode) {
                  onConnectSourceChange(null)
                }
                val threshold = with(density) { 22.dp.toPx() }
                val hitEdge = edges
                  .mapNotNull { edge ->
                    val geometry = geometryOf(edge) ?: return@mapNotNull null
                    var best = Float.MAX_VALUE
                    for (step in 0..12) {
                      val point = pointOn(geometry.start, geometry.control, geometry.end, step / 12f)
                      best = min(best, (point - tap).getDistance())
                    }
                    if (best <= threshold) edge to best else null
                  }
                  .minByOrNull { it.second }
                if (hitEdge != null) {
                  onSelectEdge(if (hitEdge.first.id == selectedEdgeId) "" else hitEdge.first.id)
                  onSelectNode("")
                } else {
                  onSelectNode("")
                  onSelectEdge("")
                }
              }
            }
          }
        },
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val arrowLen = 8f * density.density
        edges.forEach { edge ->
          val geometry = geometryOf(edge) ?: return@forEach
          val isEdgeActive = when {
            hasEdgeSelection -> edge.id == selectedEdgeId
            hasNodeSelection -> edge.from == selectedNodeId || edge.to == selectedNodeId
            else -> false
          }
          val strokeColor = when {
            isEdgeActive -> activeLineColor
            hasNodeSelection || hasEdgeSelection -> fadedLineColor
            else -> lineColor
          }
          val strokeW = (if (isEdgeActive) 2.4f else 1.5f) * density.density
          val path = Path().apply {
            moveTo(geometry.start.x, geometry.start.y)
            // 二次曲线用三次贝塞尔等价表示：控制点各取三分之二
            cubicTo(
              geometry.start.x + (geometry.control.x - geometry.start.x) * 2f / 3f,
              geometry.start.y + (geometry.control.y - geometry.start.y) * 2f / 3f,
              geometry.end.x + (geometry.control.x - geometry.end.x) * 2f / 3f,
              geometry.end.y + (geometry.control.y - geometry.end.y) * 2f / 3f,
              geometry.end.x,
              geometry.end.y,
            )
          }
          drawPath(path, color = strokeColor, style = Stroke(width = strokeW))
          if (directed) {
            val beforeEnd = pointOn(geometry.start, geometry.control, geometry.end, 0.9f)
            val angle = atan2(geometry.end.y - beforeEnd.y, geometry.end.x - beforeEnd.x)
            // 箭头停在目标节点边缘稍稍外一点
            val tip = Offset(
              geometry.end.x - cos(angle) * arrowLen * 0.9f,
              geometry.end.y - sin(angle) * arrowLen * 0.9f,
            )
            val wing1 = Offset(
              tip.x - arrowLen * cos(angle - 0.48f),
              tip.y - arrowLen * sin(angle - 0.48f),
            )
            val wing2 = Offset(
              tip.x - arrowLen * cos(angle + 0.48f),
              tip.y - arrowLen * sin(angle + 0.48f),
            )
            val arrow = Path().apply {
              moveTo(tip.x, tip.y)
              lineTo(wing1.x, wing1.y)
              lineTo(wing2.x, wing2.y)
              close()
            }
            drawPath(arrow, color = strokeColor)
          }
        }
      }

      val labelFontSize = with(density) { 11.sp.toPx() }
      val labelHalfHeight = with(density) { 12.dp.toPx() }
      val labelShift = with(density) { 26.dp.toPx() }
      val placedLabels = mutableListOf<Pair<Offset, Float>>()

      fun labelHalfWidthOf(text: String): Float {
        val em = text.sumOf { if (it.code > 0x2E7F) 1.0 else 0.58 }.toFloat()
        val padding = with(density) { 16.dp.toPx() }
        return ((em * labelFontSize + padding) / 2f).coerceAtMost(with(density) { 62.dp.toPx() })
      }

      /** 标签有没有整个落在看得见的这块地方里 */
      fun insideView(point: Offset, halfWidth: Float): Boolean =
        point.x >= halfWidth && point.x <= areaWidth - halfWidth &&
          point.y >= labelHalfHeight && point.y <= areaHeight - labelHalfHeight

      /** 这个点压住了几个节点 */
      fun nodeHits(point: Offset, halfWidth: Float): Int {
        var count = 0
        for ((id, position) in positions) {
          val size = sizes[id] ?: continue
          val center = offset + position * scale
          val halfW = size.width / 2f * scale
          val halfH = size.height / 2f * scale
          if (abs(center.x - point.x) < halfW + halfWidth && abs(center.y - point.y) < halfH + labelHalfHeight) {
            count++
          }
        }
        return count
      }

      fun labelFits(point: Offset, halfWidth: Float): Boolean {
        if (!insideView(point, halfWidth)) return false
        if (nodeHits(point, halfWidth) > 0) return false
        return placedLabels.none { (placed, placedHalfWidth) ->
          abs(placed.x - point.x) < placedHalfWidth + halfWidth && abs(placed.y - point.y) < labelHalfHeight * 2
        }
      }

      /** 这个位置压住了多少东西：节点与已经放好的标签各算一个，越少越好 */
      fun overlapCount(point: Offset, halfWidth: Float): Int {
        var count = nodeHits(point, halfWidth)
        placedLabels.forEach { (placed, placedHalfWidth) ->
          if (abs(placed.x - point.x) < placedHalfWidth + halfWidth &&
            abs(placed.y - point.y) < labelHalfHeight * 2
          ) {
            count++
          }
        }
        return count
      }

      // 先把所有关系名的位置算好，标签要画在节点上面
      val labelPlacements = mutableListOf<Triple<GraphEdge, Offset, Boolean>>()
      edges.forEach { edge ->
        val geometry = geometryOf(edge) ?: return@forEach
        if (edge.label.isBlank()) {
          return@forEach
        }
        val delta = geometry.end - geometry.start
        val length = delta.getDistance().coerceAtLeast(1f)
        val unit = Offset(-delta.y / length, delta.x / length)
        val halfWidth = labelHalfWidthOf(edge.label)
        val candidates = sequence {
          // 图密的时候候选位置给得宽一些：沿连线多取几处，再往两侧多挪几档
          listOf(0.5f, 0.4f, 0.6f, 0.3f, 0.7f, 0.2f, 0.8f, 0.14f, 0.86f).forEach { ratio ->
            listOf(0f, labelShift, -labelShift, labelShift * 2, -labelShift * 2, labelShift * 3, -labelShift * 3)
              .forEach { shift ->
                yield(pointOn(geometry.start, geometry.control, geometry.end, ratio) + unit * shift)
              }
          }
        }.toList()
        // 摆得下就挑第一个摆得下的；一个都摆不下就挑压住东西最少的：
        // 关系名是这张图要读的内容，选中相关的人物或连线时一定要看得见
        val fitting = candidates.firstOrNull { labelFits(it, halfWidth) }
        val middle = fitting
          ?: candidates.filter { insideView(it, halfWidth) }.minByOrNull { overlapCount(it, halfWidth) }
          ?: return@forEach
        placedLabels += middle to halfWidth
        labelPlacements += Triple(edge, middle, fitting != null)
      }

      nodes.forEach { node ->
        val position = positions[node.id] ?: return@forEach
        val nodeSize = sizes[node.id] ?: return@forEach
        val selected = node.id == selectedNodeId || node.id == connectSource
        val connected = when {
          hasEdgeSelection -> edges.any { it.id == selectedEdgeId && (it.from == node.id || it.to == node.id) }
          hasNodeSelection -> node.id in connectedNodes
          else -> true
        }
        val isCharacter = node.kind == GraphNodeKind.CHARACTER
        val shape = if (isCharacter) RoundedCornerShape(100) else RoundedCornerShape(8.dp)
        val point = offset + position * scale
        // 连得越多的节点字越大、块越大，一眼能看出谁是主角
        val level = min(degrees[node.id] ?: 0, 6) / 6f
        val baseStyle = MaterialTheme.typography.labelMedium
        val nodeStyle = baseStyle.copy(fontSize = baseStyle.fontSize * (1f + level * 0.1f))
        // 节点块就是布局里给它的那块地方：连线在块的边缘收住，块自己也得正好摆在那里
        val boxWidth = with(density) { nodeSize.width.toDp() } * scale
        val boxHeight = with(density) { nodeSize.height.toDp() } * scale
        Text(
          text = node.label,
          style = nodeStyle,
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
          color = if (isCharacter) {
            MaterialTheme.colorScheme.onPrimaryContainer
          } else {
            MaterialTheme.colorScheme.onSurface
          },
          textAlign = TextAlign.Center,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier
            .offset { IntOffset(point.x.roundToInt(), point.y.roundToInt()) }
            .graphicsLayer {
              translationX = -size.width / 2f
              translationY = -size.height / 2f
            }
            .alpha(if (connected) 1f else 0.42f)
            .size(width = boxWidth, height = boxHeight)
            .clip(shape)
            .background(
              if (isCharacter) {
                MaterialTheme.colorScheme.primaryContainer
              } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
              },
            )
            .border(
              width = if (selected) 2.dp else 1.dp,
              color = when {
                selected -> MaterialTheme.colorScheme.primary
                isCharacter -> MaterialTheme.colorScheme.outlineVariant
                else -> MaterialTheme.colorScheme.outline
              },
              shape = shape,
            )
            .padding(horizontal = (10f + level * 4f).dp, vertical = 6.dp),
        )
      }

      // 关系名画在节点上面：图密的时候它会压在节点上，有底色所以还读得清
      labelPlacements.forEach { (edge, middle, fits) ->
        val isEdgeActive = when {
          hasEdgeSelection -> edge.id == selectedEdgeId
          hasNodeSelection -> edge.from == selectedNodeId || edge.to == selectedNodeId
          else -> false
        }
        // 放不下又没人选中的关系名先不画，免得把人物名盖住
        if (!fits && !isEdgeActive) {
          return@forEach
        }
        Text(
          text = edge.label,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = if (isEdgeActive) FontWeight.SemiBold else FontWeight.Normal,
          color = if (isEdgeActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier
            .offset { IntOffset(middle.x.roundToInt(), middle.y.roundToInt()) }
            .graphicsLayer {
              translationX = -size.width / 2f
              translationY = -size.height / 2f
            }
            .alpha(if ((hasNodeSelection || hasEdgeSelection) && !isEdgeActive) 0.45f else 1f)
            .widthIn(max = 112.dp)
            .clip(RoundedCornerShape(100))
            .background(labelBackground)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        )
      }

      AnimatedVisibility(
        visible = isTransformed,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(10.dp),
      ) {
        Text(
          text = s["graph.resetView"],
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier
            .clip(RoundedCornerShape(100))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(100))
            .clickable {
              scale = 1f
              offset = Offset.Zero
            }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        )
      }
    }
  }
}
