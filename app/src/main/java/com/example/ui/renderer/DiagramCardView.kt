package com.example.ui.renderer

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.DiagramKind
import com.example.data.model.MessageBlock
import com.example.localization.LocalAppStrings
import com.example.ui.theme.RonovaPalette
import com.example.ui.theme.RonovaThemeMode
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.paletteForMode
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * Self-contained offline HTML5/SVG/Canvas diagram & chart builder with zero network dependencies.
 */
object DiagramHtmlBuilder {

    private val SCRIPT_TAG_REGEX = Regex("(?is)<script\\b[^>]*>.*?</script>")
    private val EVENT_HANDLER_REGEX = Regex("(?is)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)")

    fun sanitizeSvg(rawSvg: String): String {
        return rawSvg
            .replace(SCRIPT_TAG_REGEX, "")
            .replace(EVENT_HANDLER_REGEX, "")
            .trim()
    }

    /**
     * Normalizes chart/chartjs JSON specs (standard Chart.js object OR compact {type, labels, values})
     * into a predictable JSON string for our offline Canvas renderer.
     */
    fun normalizeChartSpecJson(raw: String): String {
        val trimmed = raw.trim()
        val parsed = runCatching { JSONObject(trimmed) }.getOrNull() ?: return JSONObject().apply {
            put("type", "bar")
            put("labels", JSONArray())
            put("datasets", JSONArray())
            put("parseError", true)
        }.toString()

        val chartType = parsed.optString("type", "bar").trim().lowercase().ifEmpty { "bar" }
        val dataObj = parsed.optJSONObject("data") ?: parsed
        val labels = dataObj.optJSONArray("labels") ?: JSONArray()
        val datasets = dataObj.optJSONArray("datasets") ?: JSONArray().apply {
            val simpleValues = dataObj.optJSONArray("values")
            if (simpleValues != null) {
                put(JSONObject().apply {
                    put("label", parsed.optString("title", "Series 1"))
                    put("data", simpleValues)
                })
            }
        }
        val title = parsed.optString("title", "")
            .ifBlank { parsed.optJSONObject("options")?.optJSONObject("plugins")?.optJSONObject("title")?.optString("text").orEmpty() }

        return JSONObject().apply {
            put("type", chartType)
            put("title", title)
            put("labels", labels)
            put("datasets", datasets)
            put("parseError", datasets.length() == 0)
        }.toString()
    }

    fun chartBlockToJson(block: MessageBlock.Chart): String {
        val datasets = JSONArray().apply {
            block.series.forEach { s ->
                put(JSONObject().apply {
                    put("label", s.name)
                    put("data", JSONArray(s.values.map { it.toDouble() }))
                })
            }
        }
        return JSONObject().apply {
            put("type", block.chartType.ifBlank { "bar" })
            put("data", JSONObject().apply {
                put("labels", JSONArray(block.x))
                put("datasets", datasets)
            })
        }.toString()
    }

    fun buildHtml(
        kind: DiagramKind,
        rawCode: String,
        palette: RonovaPalette = paletteForMode(RonovaThemeMode.CRIMSON)
    ): String {
        return when (kind) {
            DiagramKind.SVG -> buildSvgHtml(rawCode, palette)
            DiagramKind.CHART -> buildChartHtml(rawCode, palette)
            DiagramKind.MERMAID -> buildMermaidHtml(rawCode, palette)
        }
    }

    private fun buildSvgHtml(rawSvg: String, palette: RonovaPalette): String {
        val safeSvg = sanitizeSvg(rawSvg)
        return """
            <!DOCTYPE html>
            <html dir="ltr">
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes">
              <style>
                html, body { margin:0; padding:8px; background:transparent; color:${palette.textHex}; font-family:sans-serif; display:flex; justify-content:center; align-items:center; min-height:180px; box-sizing:border-box; direction:ltr; unicode-bidi:isolate; }
                svg { max-width:100%; height:auto; display:block; }
              </style>
            </head>
            <body>
              $safeSvg
            </body>
            </html>
        """.trimIndent()
    }

    private fun buildChartHtml(rawJson: String, palette: RonovaPalette): String {
        val specJson = normalizeChartSpecJson(rawJson)
        return """
            <!DOCTYPE html>
            <html dir="ltr">
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=4.0, user-scalable=yes">
              <style>
                html, body { margin:0; padding:6px; background:transparent; color:${palette.textHex}; font-family:sans-serif; direction:ltr; }
                #wrap { width:100%; box-sizing:border-box; }
                #title { font-size:13px; font-weight:700; color:${palette.textHex}; text-align:center; margin-bottom:6px; }
                canvas { width:100%; height:220px; display:block; }
                #legend { display:flex; flex-wrap:wrap; gap:8px; justify-content:center; margin-top:6px; font-size:11px; color:${palette.mutedHex}; }
                .leg-item { display:flex; align-items:center; gap:5px; }
                .leg-dot { width:9px; height:9px; border-radius:2px; display:inline-block; }
              </style>
            </head>
            <body>
              <div id="wrap">
                <div id="title"></div>
                <canvas id="c"></canvas>
                <div id="legend"></div>
              </div>
              <script>
                (function() {
                  const spec = $specJson;
                  const palette = ['${palette.accentHex}','${palette.flareHex}','#10B981','#38BDF8','#A855F7','#EAB308','#FB7185'];
                  const titleEl = document.getElementById('title');
                  if (spec.title) titleEl.textContent = spec.title;
                  const canvas = document.getElementById('c');
                  const dpr = window.devicePixelRatio || 1;
                  const cssW = Math.max(280, window.innerWidth - 16);
                  const cssH = 220;
                  canvas.width = cssW * dpr;
                  canvas.height = cssH * dpr;
                  canvas.style.width = cssW + 'px';
                  canvas.style.height = cssH + 'px';
                  const ctx = canvas.getContext('2d');
                  ctx.scale(dpr, dpr);

                  const datasets = Array.isArray(spec.datasets) ? spec.datasets : [];
                  const labels = Array.isArray(spec.labels) ? spec.labels : [];
                  const type = (spec.type || 'bar').toLowerCase();

                  if (spec.parseError || datasets.length === 0) {
                    ctx.fillStyle = '#A1A1AA';
                    ctx.font = '12px sans-serif';
                    ctx.fillText('Unable to parse chart data — switch to Code view.', 14, 110);
                    return;
                  }

                  const legendEl = document.getElementById('legend');
                  datasets.forEach((ds, idx) => {
                    const color = (Array.isArray(ds.borderColor) ? ds.borderColor[0] : ds.borderColor)
                      || (Array.isArray(ds.backgroundColor) ? ds.backgroundColor[0] : ds.backgroundColor)
                      || palette[idx % palette.length];
                    const item = document.createElement('div');
                    item.className = 'leg-item';
                    item.innerHTML = '<span class="leg-dot" style="background:' + color + '"></span><span>' + (ds.label || ('Series ' + (idx + 1))) + '</span>';
                    legendEl.appendChild(item);
                  });

                  if (type === 'pie' || type === 'doughnut') {
                    const vals = (datasets[0].data || []).map(v => Math.max(0, Number(v) || 0));
                    const total = vals.reduce((a, b) => a + b, 0) || 1;
                    const cx = cssW / 2, cy = cssH / 2, r = Math.min(cssW, cssH) * 0.38;
                    let angle = -Math.PI / 2;
                    legendEl.innerHTML = '';
                    vals.forEach((v, i) => {
                      const slice = (v / total) * Math.PI * 2;
                      const col = (Array.isArray(datasets[0].backgroundColor) ? datasets[0].backgroundColor[i] : null) || palette[i % palette.length];
                      ctx.beginPath();
                      ctx.moveTo(cx, cy);
                      ctx.arc(cx, cy, r, angle, angle + slice);
                      ctx.closePath();
                      ctx.fillStyle = col;
                      ctx.fill();
                      ctx.strokeStyle = '#0B0B0D';
                      ctx.lineWidth = 1.5;
                      ctx.stroke();
                      const item = document.createElement('div');
                      item.className = 'leg-item';
                      item.innerHTML = '<span class="leg-dot" style="background:' + col + '"></span><span>' + (labels[i] ?? ('Item ' + (i+1))) + ' (' + v + ')</span>';
                      legendEl.appendChild(item);
                      angle += slice;
                    });
                    if (type === 'doughnut') {
                      ctx.beginPath();
                      ctx.arc(cx, cy, r * 0.48, 0, Math.PI * 2);
                      ctx.fillStyle = '#121216';
                      ctx.fill();
                    }
                    return;
                  }

                  const padL = 40, padR = 14, padT = 14, padB = 30;
                  const plotW = cssW - padL - padR;
                  const plotH = cssH - padT - padB;

                  if (type === 'scatter') {
                    let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
                    datasets.forEach(ds => (ds.data || []).forEach(pt => {
                      const px = Number(pt.x ?? 0), py = Number(pt.y ?? 0);
                      minX = Math.min(minX, px); maxX = Math.max(maxX, px);
                      minY = Math.min(minY, py); maxY = Math.max(maxY, py);
                    }));
                    if (!isFinite(minX)) { minX = 0; maxX = 1; minY = 0; maxY = 1; }
                    if (maxX === minX) maxX = minX + 1;
                    if (maxY === minY) maxY = minY + 1;
                    ctx.strokeStyle = 'rgba(255,255,255,0.10)';
                    for (let g = 0; g <= 4; g++) {
                      const y = padT + (plotH * g / 4);
                      ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(cssW - padR, y); ctx.stroke();
                    }
                    datasets.forEach((ds, dIdx) => {
                      ctx.fillStyle = palette[dIdx % palette.length];
                      (ds.data || []).forEach(pt => {
                        const px = padL + ((Number(pt.x ?? 0) - minX) / (maxX - minX)) * plotW;
                        const py = padT + plotH - ((Number(pt.y ?? 0) - minY) / (maxY - minY)) * plotH;
                        ctx.beginPath(); ctx.arc(px, py, 4.2, 0, Math.PI * 2); ctx.fill();
                      });
                    });
                    return;
                  }

                  let allNums = [];
                  datasets.forEach(ds => (ds.data || []).forEach(v => allNums.push(Number(v) || 0)));
                  const maxVal = Math.max(1, ...allNums);
                  const minVal = Math.min(0, ...allNums);
                  const span = (maxVal - minVal) || 1;
                  const count = Math.max(labels.length, ...datasets.map(d => (d.data || []).length), 1);

                  ctx.strokeStyle = 'rgba(255,255,255,0.10)';
                  ctx.fillStyle = '#A1A1AA';
                  ctx.font = '10px sans-serif';
                  for (let g = 0; g <= 4; g++) {
                    const gy = padT + (plotH * g / 4);
                    ctx.beginPath(); ctx.moveTo(padL, gy); ctx.lineTo(cssW - padR, gy); ctx.stroke();
                    const tick = (maxVal - (span * g / 4));
                    ctx.fillText(Number.isInteger(tick) ? String(tick) : tick.toFixed(1), 4, gy + 3);
                  }

                  const groupW = plotW / count;
                  for (let i = 0; i < count; i++) {
                    const lbl = String(labels[i] ?? (i + 1)).slice(0, 9);
                    ctx.fillStyle = '#A1A1AA';
                    ctx.textAlign = 'center';
                    ctx.fillText(lbl, padL + groupW * (i + 0.5), cssH - 8);
                  }
                  ctx.textAlign = 'left';

                  if (type === 'line') {
                    datasets.forEach((ds, dIdx) => {
                      const col = (Array.isArray(ds.borderColor) ? ds.borderColor[0] : ds.borderColor) || palette[dIdx % palette.length];
                      ctx.strokeStyle = col;
                      ctx.lineWidth = 2.2;
                      ctx.beginPath();
                      const pts = ds.data || [];
                      pts.forEach((val, idx) => {
                        const x = padL + groupW * (idx + 0.5);
                        const y = padT + plotH - (((Number(val) || 0) - minVal) / span) * plotH;
                        if (idx === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
                      });
                      ctx.stroke();
                      ctx.fillStyle = col;
                      pts.forEach((val, idx) => {
                        const x = padL + groupW * (idx + 0.5);
                        const y = padT + plotH - (((Number(val) || 0) - minVal) / span) * plotH;
                        ctx.beginPath(); ctx.arc(x, y, 3.6, 0, Math.PI * 2); ctx.fill();
                      });
                    });
                  } else {
                    const zeroY = padT + plotH - ((0 - minVal) / span) * plotH;
                    const subW = Math.max(6, (groupW * 0.72) / datasets.length);
                    datasets.forEach((ds, dIdx) => {
                      const baseCol = palette[dIdx % palette.length];
                      (ds.data || []).forEach((val, idx) => {
                        const num = Number(val) || 0;
                        const yVal = padT + plotH - ((num - minVal) / span) * plotH;
                        const x = padL + groupW * idx + (groupW * 0.14) + dIdx * subW;
                        const barH = Math.abs(zeroY - yVal);
                        const topY = Math.min(zeroY, yVal);
                        ctx.fillStyle = (Array.isArray(ds.backgroundColor) ? ds.backgroundColor[idx] : ds.backgroundColor) || baseCol;
                        ctx.fillRect(x, topY, Math.max(4, subW - 2), Math.max(2, barH));
                      });
                    });
                  }
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun buildMermaidHtml(rawMermaid: String, palette: RonovaPalette): String {
        val quotedSource = JSONObject.quote(rawMermaid.trim())
        return """
            <!DOCTYPE html>
            <html dir="ltr">
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes">
              <style>
                html, body { margin:0; padding:8px; background:transparent; color:${palette.textHex}; font-family:sans-serif; direction:ltr; }
                #out { width:100%; overflow:auto; display:flex; justify-content:center; }
                svg { max-width:100%; height:auto; }
                pre { white-space:pre-wrap; font-size:12px; color:${palette.textHex}; background:${palette.surfaceHex}; padding:10px; border-radius:8px; border:1px solid ${palette.borderHex}; }
              </style>
            </head>
            <body>
              <div id="out"></div>
              <script>
                (function() {
                  const ACCENT = '${palette.accentHex}';
                  const BORDER = '${palette.borderHex}';
                  const BG = '${palette.backgroundHex}';
                  const SURF = '${palette.surfaceHex}';
                  const TEXT = '${palette.textHex}';
                  const src = $quotedSource;
                  const out = document.getElementById('out');
                  const lines = src.split(/\r?\n/).map(l => l.trim()).filter(l => l && !l.startsWith('%%'));
                  if (!lines.length) { out.innerHTML = '<pre>(empty diagram)</pre>'; return; }

                  function esc(s) {
                    return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
                  }

                  const header = lines[0].toLowerCase();

                  // 1. Sequence Diagram
                  if (header.startsWith('sequencediagram')) {
                    const participants = [];
                    const pMap = {};
                    const msgs = [];
                    function ensureP(id, label) {
                      if (!pMap[id]) {
                        pMap[id] = participants.length;
                        participants.push({ id, label: label || id });
                      }
                    }
                    for (let i = 1; i < lines.length; i++) {
                      const l = lines[i];
                      const pm = l.match(/^(?:participant|actor)\s+([A-Za-z0-9_]+)(?:\s+as\s+(.+))?$/i);
                      if (pm) { ensureP(pm[1], pm[2] || pm[1]); continue; }
                      const mm = l.match(/^([A-Za-z0-9_]+)\s*(--?>>?|--?>)\s*([A-Za-z0-9_]+)\s*:\s*(.*)$/);
                      if (mm) {
                        ensureP(mm[1]); ensureP(mm[3]);
                        msgs.push({ from: mm[1], arrow: mm[2], to: mm[3], text: mm[4] || '' });
                      }
                    }
                    if (!participants.length) { out.innerHTML = '<pre>' + esc(src) + '</pre>'; return; }
                    const colW = 132, padX = 24, topY = 20, boxH = 34, stepY = 46;
                    const w = Math.max(300, participants.length * colW + padX * 2);
                    const h = topY + boxH + (msgs.length + 1) * stepY + 24;
                    let svg = '<svg viewBox="0 0 ' + w + ' ' + h + '" width="' + w + '" height="' + h + '" xmlns="http://www.w3.org/2000/svg">';
                    svg += '<defs><marker id="arr" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse"><path d="M 0 1 L 10 5 L 0 9 z" fill="' + ACCENT + '"/></marker></defs>';
                    participants.forEach((p, idx) => {
                      const cx = padX + idx * colW + colW / 2;
                      svg += '<line x1="' + cx + '" y1="' + (topY + boxH) + '" x2="' + cx + '" y2="' + (h - 14) + '" stroke="' + BORDER + '" stroke-dasharray="4 4" stroke-width="1.4"/>';
                      svg += '<rect x="' + (cx - 52) + '" y="' + topY + '" width="104" height="' + boxH + '" rx="8" fill="' + SURF + '" stroke="' + ACCENT + '" stroke-width="1.4"/>';
                      svg += '<text x="' + cx + '" y="' + (topY + 21) + '" fill="' + TEXT + '" font-size="11.5" font-weight="600" text-anchor="middle">' + esc(p.label.slice(0,15)) + '</text>';
                    });
                    msgs.forEach((m, idx) => {
                      const y = topY + boxH + 34 + idx * stepY;
                      const x1 = padX + pMap[m.from] * colW + colW / 2;
                      const x2 = padX + pMap[m.to] * colW + colW / 2;
                      const dashed = m.arrow.startsWith('--') ? ' stroke-dasharray="5 3"' : '';
                      svg += '<line x1="' + x1 + '" y1="' + y + '" x2="' + x2 + '" y2="' + y + '" stroke="' + ACCENT + '" stroke-width="1.8"' + dashed + ' marker-end="url(#arr)"/>';
                      svg += '<text x="' + ((x1 + x2) / 2) + '" y="' + (y - 6) + '" fill="' + TEXT + '" font-size="10.5" text-anchor="middle">' + esc(m.text.slice(0, 28)) + '</text>';
                    });
                    svg += '</svg>';
                    out.innerHTML = svg;
                    return;
                  }

                  // 2. Flowchart / Graph / StateDiagram
                  const isLR = /\b(LR|RL)\b/i.test(header);
                  const nodes = {};
                  const order = [];
                  const edges = [];

                  function parseNodeToken(tok) {
                    tok = tok.trim();
                    const patterns = [
                      [/^([A-Za-z0-9_\-\.\*]+)\(\((.+)\)\)$/, 'circle'],
                      [/^([A-Za-z0-9_\-\.\*]+)\(\[(.+)\]\)$/, 'pill'],
                      [/^([A-Za-z0-9_\-\.\*]+)\{(.+)\}$/, 'diamond'],
                      [/^([A-Za-z0-9_\-\.\*]+)\[(.+)\]$/, 'rect'],
                      [/^([A-Za-z0-9_\-\.\*]+)\((.+)\)$/, 'round']
                    ];
                    for (const [rx, shape] of patterns) {
                      const m = tok.match(rx);
                      if (m) return { id: m[1], label: m[2].replace(/^["']|["']$/g,''), shape };
                    }
                    const idOnly = tok.replace(/^["']|["']$/g,'');
                    return { id: idOnly, label: idOnly === '[*]' ? '●' : idOnly, shape: idOnly === '[*]' ? 'circle' : 'round' };
                  }
                  function ensureNode(tok) {
                    const parsed = parseNodeToken(tok);
                    if (!nodes[parsed.id]) {
                      nodes[parsed.id] = parsed;
                      order.push(parsed.id);
                    } else if (parsed.label !== parsed.id) {
                      nodes[parsed.id].label = parsed.label;
                      nodes[parsed.id].shape = parsed.shape;
                    }
                    return parsed.id;
                  }

                  for (let i = 1; i < lines.length; i++) {
                    const l = lines[i];
                    if (/^(subgraph|end|direction|style|classDef|class|linkStyle)\b/i.test(l)) continue;
                    const em = l.match(/^(.+?)\s*(?:--\s*([^->]+?)\s*-->|-->\|([^|]+)\||-->|-\.->|==>|--?>)\s*(.+)$/);
                    if (em) {
                      const lhs = ensureNode(em[1]);
                      let rhsRaw = em[4];
                      let edgeLabel = (em[2] || em[3] || '').trim();
                      const colonSplit = rhsRaw.match(/^(.+?)\s*:\s*(.+)$/);
                      if (colonSplit && header.startsWith('statediagram')) {
                        rhsRaw = colonSplit[1];
                        edgeLabel = colonSplit[2].trim();
                      }
                      const rhs = ensureNode(rhsRaw);
                      edges.push({ from: lhs, to: rhs, label: edgeLabel });
                    } else {
                      const sm = l.match(/^state\s+"([^"]+)"\s+as\s+([A-Za-z0-9_]+)$/i);
                      if (sm) {
                        nodes[sm[2]] = { id: sm[2], label: sm[1], shape: 'round' };
                        if (!order.includes(sm[2])) order.push(sm[2]);
                      } else if (/^[A-Za-z0-9_]+[\[\(\{]/.test(l)) {
                        ensureNode(l);
                      }
                    }
                  }

                  if (!order.length) {
                    out.innerHTML = '<pre>' + esc(src) + '</pre>';
                    return;
                  }

                  // Assign topological levels via BFS
                  const inDeg = {};
                  order.forEach(id => inDeg[id] = 0);
                  edges.forEach(e => { if (e.from !== e.to) inDeg[e.to] = (inDeg[e.to] || 0) + 1; });
                  const level = {};
                  const queue = order.filter(id => inDeg[id] === 0);
                  if (!queue.length) queue.push(order[0]);
                  queue.forEach(id => level[id] = 0);
                  let qIdx = 0;
                  while (qIdx < queue.length) {
                    const cur = queue[qIdx++];
                    edges.filter(e => e.from === cur).forEach(e => {
                      const nextL = (level[cur] || 0) + 1;
                      if (level[e.to] === undefined || (nextL > level[e.to] && nextL <= order.length)) {
                        level[e.to] = nextL;
                        if (!queue.includes(e.to)) queue.push(e.to);
                      }
                    });
                  }
                  order.forEach(id => { if (level[id] === undefined) level[id] = 0; });

                  const byLevel = {};
                  let maxLvl = 0;
                  order.forEach(id => {
                    const lv = level[id];
                    maxLvl = Math.max(maxLvl, lv);
                    if (!byLevel[lv]) byLevel[lv] = [];
                    byLevel[lv].push(id);
                  });

                  const nodeW = 128, nodeH = 42, gapX = 34, gapY = 48, pad = 22;
                  const maxPerRank = Math.max(1, ...Object.values(byLevel).map(a => a.length));
                  const svgW = isLR ? (pad * 2 + (maxLvl + 1) * (nodeW + gapX) - gapX) : Math.max(280, pad * 2 + maxPerRank * (nodeW + gapX) - gapX);
                  const svgH = isLR ? Math.max(200, pad * 2 + maxPerRank * (nodeH + gapY) - gapY) : (pad * 2 + (maxLvl + 1) * (nodeH + gapY) - gapY);

                  const coords = {};
                  Object.keys(byLevel).forEach(lvStr => {
                    const lv = Number(lvStr);
                    const arr = byLevel[lv];
                    arr.forEach((id, idx) => {
                      if (isLR) {
                        const x = pad + lv * (nodeW + gapX);
                        const spanH = arr.length * nodeH + (arr.length - 1) * gapY;
                        const y = (svgH - spanH) / 2 + idx * (nodeH + gapY);
                        coords[id] = { x, y, cx: x + nodeW / 2, cy: y + nodeH / 2 };
                      } else {
                        const spanW = arr.length * nodeW + (arr.length - 1) * gapX;
                        const x = (svgW - spanW) / 2 + idx * (nodeW + gapX);
                        const y = pad + lv * (nodeH + gapY);
                        coords[id] = { x, y, cx: x + nodeW / 2, cy: y + nodeH / 2 };
                      }
                    });
                  });

                  let svg = '<svg viewBox="0 0 ' + svgW + ' ' + svgH + '" width="' + svgW + '" height="' + svgH + '" xmlns="http://www.w3.org/2000/svg">';
                  svg += '<defs><marker id="marr" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse"><path d="M 0 1 L 10 5 L 0 9 z" fill="' + ACCENT + '"/></marker></defs>';

                  edges.forEach(e => {
                    const a = coords[e.from], b = coords[e.to];
                    if (!a || !b) return;
                    let x1 = a.cx, y1 = a.cy, x2 = b.cx, y2 = b.cy;
                    if (isLR) { x1 = a.x + nodeW; x2 = b.x; } else { y1 = a.y + nodeH; y2 = b.y; }
                    if (e.from === e.to) return;
                    const mx = (x1 + x2) / 2, my = (y1 + y2) / 2;
                    svg += '<path d="M ' + x1 + ' ' + y1 + ' Q ' + mx + ' ' + my + ' ' + x2 + ' ' + y2 + '" fill="none" stroke="' + ACCENT + '" stroke-width="1.6" marker-end="url(#marr)"/>';
                    if (e.label) {
                      svg += '<rect x="' + (mx - 28) + '" y="' + (my - 9) + '" width="56" height="16" rx="4" fill="' + BG + '"/>';
                      svg += '<text x="' + mx + '" y="' + (my + 2) + '" fill="' + TEXT + '" font-size="9.5" text-anchor="middle">' + esc(e.label.slice(0, 14)) + '</text>';
                    }
                  });

                  order.forEach(id => {
                    const n = nodes[id], c = coords[id];
                    if (n.shape === 'diamond') {
                      const pts = c.cx + ',' + c.y + ' ' + (c.x + nodeW) + ',' + c.cy + ' ' + c.cx + ',' + (c.y + nodeH) + ' ' + c.x + ',' + c.cy;
                      svg += '<polygon points="' + pts + '" fill="' + SURF + '" stroke="' + ACCENT + '" stroke-width="1.5"/>';
                    } else if (n.shape === 'circle') {
                      svg += '<circle cx="' + c.cx + '" cy="' + c.cy + '" r="' + (nodeH * 0.45) + '" fill="' + SURF + '" stroke="' + ACCENT + '" stroke-width="1.6"/>';
                    } else {
                      const rx = (n.shape === 'pill') ? 21 : (n.shape === 'round' ? 12 : 5);
                      svg += '<rect x="' + c.x + '" y="' + c.y + '" width="' + nodeW + '" height="' + nodeH + '" rx="' + rx + '" fill="' + SURF + '" stroke="' + ACCENT + '" stroke-width="1.5"/>';
                    }
                    svg += '<text x="' + c.cx + '" y="' + (c.cy + 4) + '" fill="' + TEXT + '" font-size="11" font-weight="600" text-anchor="middle">' + esc(n.label.slice(0, 18)) + '</text>';
                  });

                  svg += '</svg>';
                  out.innerHTML = svg;
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}

@Composable
fun DiagramCardView(
    kind: DiagramKind,
    rawCode: String,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    val strings = LocalAppStrings.current
    val clipboardManager = LocalClipboardManager.current
    var isCopied by remember { mutableStateOf(false) }
    var showCode by rememberSaveable(rawCode) { mutableStateOf(false) }
    var showZoomDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isCopied) {
        if (isCopied) {
            delay(2000)
            isCopied = false
        }
    }

    val htmlPayload = remember(kind, rawCode, palette.mode) {
        DiagramHtmlBuilder.buildHtml(kind, rawCode, palette)
    }

    val badgeIcon = when (kind) {
        DiagramKind.MERMAID -> Icons.Default.Hub
        DiagramKind.CHART -> Icons.Default.BarChart
        DiagramKind.SVG -> Icons.Default.Image
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .testTag("diagram_card_${kind.name.lowercase()}"),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
            border = CardDefaults.outlinedCardBorder().copy(
                brush = SolidColor(palette.accent.copy(alpha = 0.55f)),
                width = 1.dp
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceElevated)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = kind.badgeLabel,
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = kind.badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.9.sp
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showCode = !showCode }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("diagram_toggle_code_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (showCode) Icons.Default.Visibility else Icons.Default.Code,
                                contentDescription = if (showCode) strings.visual else strings.code,
                                tint = palette.accentFlare,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (showCode) strings.visual else strings.code,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accentFlare,
                                fontSize = 11.sp
                            )
                        }

                        IconButton(
                            onClick = { showZoomDialog = true },
                            modifier = Modifier.testTag("diagram_expand_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fullscreen,
                                contentDescription = strings.expand,
                                tint = palette.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                clipboardManager.setText(AnnotatedString(rawCode))
                                isCopied = true
                            },
                            modifier = Modifier.testTag("diagram_copy_button")
                        ) {
                            Icon(
                                imageVector = if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = strings.copy,
                                tint = if (isCopied) StatusSuccessEmerald else palette.textPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.borderSubtle, thickness = 0.5.dp)

                if (showCode) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = rawCode,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = palette.textPrimary,
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr)
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.background.copy(alpha = 0.65f))
                            .clickable { showZoomDialog = true }
                            .padding(6.dp)
                    ) {
                        OfflineDiagramWebView(
                            html = htmlPayload,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 180.dp, max = 300.dp)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showZoomDialog = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.tapToZoom,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            fontSize = 10.5.sp
                        )
                    }
                }
            }
        }
    }

    if (showZoomDialog) {
        DiagramFullscreenZoomDialog(
            title = kind.badgeLabel,
            html = htmlPayload,
            onDismiss = { showZoomDialog = false }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfflineDiagramWebView(
    html: String,
    modifier: Modifier = Modifier
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    builtInZoomControls = false
                    displayZoomControls = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }
                webViewRef = this
                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        },
        update = { view ->
            if (view.tag != html) {
                view.tag = html
                view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        }
    )
}

@Composable
private fun DiagramFullscreenZoomDialog(
    title: String,
    html: String,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    val strings = LocalAppStrings.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .statusBarsPadding()
                .navigationBarsPadding(),
            color = palette.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceCard)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.accent
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { scale = (scale - 0.3f).coerceAtLeast(0.6f) }) {
                            Icon(Icons.Default.ZoomOut, contentDescription = "Zoom out", tint = palette.textPrimary)
                        }
                        IconButton(onClick = {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reset zoom", tint = palette.textPrimary)
                        }
                        IconButton(onClick = { scale = (scale + 0.3f).coerceAtMost(4f) }) {
                            Icon(Icons.Default.ZoomIn, contentDescription = "Zoom in", tint = palette.textPrimary)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = strings.close, tint = palette.textPrimary)
                        }
                    }
                }

                HorizontalDivider(color = palette.borderSubtle, thickness = 0.5.dp)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(0.6f, 4f)
                                offsetX += pan.x
                                offsetY += pan.y
                            }
                        }
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    OfflineDiagramWebView(
                        html = html,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY
                            )
                    )
                }
            }
        }
    }
}
