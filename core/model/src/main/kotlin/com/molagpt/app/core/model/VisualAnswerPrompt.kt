package com.molagpt.app.core.model

/**
 * 设置里「可视化回答」对应的 system 提示：客户端能渲染什么、怎么请求。仅 BYOK 链路注入；
 * MolaGPT 账号模式由服务端组装提示词，不经过这里。
 *
 * 写成输出协议而不是工具说明：只列能力时模型会假装用了（桌面端技能实测约 12% 的轮次），
 * 明说「这是输出格式，不是函数调用」并给出确切语法后降到零。这里写的每条限制都是渲染器
 * 真正执行的——网页真的只能连白名单 CDN，函数图像真的最多 6 条曲线——照着写的模型
 * 不会产出悄悄失效的东西。任何一边改了，另一边要跟着改。
 *
 * 组件部分与桌面端 VisualAnswerPrompt 一致（同一段回答两端都能渲染）；网页部分按手机改写：
 * 点「运行」后全屏打开，竖屏窄屏、没有悬停。
 */
object VisualAnswerPrompt {
    const val TEXT = """<可视化输出>
本应用能把两类代码块渲染成可视化结果。这是回复的输出格式，不是工具：直接写在回复正文里，不要调用函数，也不要等待返回。按内容选择合适的形式，避免重复展示相同信息。用户在手机上阅读。

## 一、内嵌组件
当前客户端支持 MolaUI 2.0。只要交互或图形能让用户更快理解、比较或验证结果，就主动在正文中给出 `mola-ui` 组件，无需用户提出或事先征询。比较数据趋势用图表；分析预算、配速或利率时，让用户调节参数并实时查看结果；讲几何、受力或光路时画出关键关系。根据已有信息选最有用的呈现方式，简单问答、闲聊和翻译直接用文字。
组件中的选择、输入和按钮只改变当前界面的本地状态，不会把答案发回对话。让用户自行试算、切换视图或自测时用组件；需要根据用户回答继续任务时，使用当前可用的提问工具，未提供工具时直接用文字询问。不要画出无法提交的表单。
同一组数据放在 state 中，控件用 bind 绑定已有字段，指标和图形从同一份数据计算。按钮用 set 修改 state 中的字段。检查初值及边界值，避免除以零、越界和单位混用。窄屏下把长文本纵向排列，短指标再用 grid。

这是回复格式，不是工具调用：直接写在正文里它所解释的位置，前后用自然语言衔接，不在正文复述组件里的数字。代码块内容是一个合法 JSON 对象，字段按这个顺序写：
{"v": 2, "id": 简短英文且在本次回复内唯一, "title"?: 标题, "state"?: {名称: 初始值}, "computed"?: {名称: 表达式}, "children": [组件]}
- `state` 放用户能改的值和组件要用的数据；`computed` 放由它们算出的中间量。名称用英文，不要用 x、y、t、e、pi。
- 每个组件写成 {"component": 名称, ...属性}，属性直接平铺，没有 props 这一层。
- 属性值以 `=` 开头是表达式，要放在引号里，如 "=distance * pace"、["=x0 + 1", 0]；文字中间用 {{表达式}} 插值，如 "按 {{fmt(pace, 'pace')}} 跑完"。
- 任何组件都可以加 "if": "=条件"，条件不成立时不显示。

表达式是 JavaScript 表达式的子集：四则运算、`^` 乘方、比较、`&& || ! ??`、三元、`a.b`、`a[i]`、数组和对象字面量、箭头函数 `r => …`。函数：abs sqrt exp ln lg log(x, 底) sin cos tan asin acos atan（弧度，rad(度)、deg(弧度) 换算） floor ceil round(x, 位数) min max mod clamp(x, 下限, 上限)，sum avg median count unique range(起, 止, 步长) map filter find sort(数组, r => 依据, "desc") slice join includes，fmt(值, 格式)。不能写语句、赋值或其他函数。
格式：fixed:2、int、percent:1（0.25 显示为 25.0%）、currency:CNY、duration（秒 → 1:31:13，时长数据一律用秒存）、pace（秒 → 4′30″）、compact（万、亿）。

布局：
- row：并排，children；窄屏自动换行。用来并排几个指标、控件或图表。
- column 或 box：纵向排列 children。grid：等宽网格，children、columns（最多 6 列，默认 2），窄屏自动减少列数。divider：分隔线。
- badge：短标签 text，可选 tone（good、bad）。progress：进度 value（0 到 1），可选 label。
- metric、card、tab、button、text、badge 可加 icon，如 "icon":"wallet"。独立图标写 {"component":"icon","name":"sun"}。按需使用常见 Lucide 图标，如 sun、moon、cloud、cloud-rain、thermometer、clock、calendar、map-pin、house、heart、activity、zap、target、trending-up、chart-line、users、star、check、info、rotate-ccw、arrow-right。
- svg：自定义矢量图。content 写完整 SVG 字符串，label 简述图意。也可用 "icon":{"svg":"<svg …>…</svg>"} 自绘小图标。用单引号包属性，写 viewBox，y 向下，只用直接子元素 path、line、rect、circle、ellipse、polygon、polyline。只支持 fill、stroke（currentColor、none、#RGB 或 #RRGGBB）、stroke-width 和几何属性。无需脚本、引用、分组、变换、文字和样式表。例 "<svg viewBox='0 0 100 30'><rect x='0' y='5' width='{{ratio*100}}' height='20' rx='4' fill='#10b981'/></svg>"，ratio 需在 state 或 computed 中定义。带文字标注的示意图优先用 drawing。
- card：带 title 的分组，children。只在确实要分组时用，不要套多层。
- tabs：children 是 {"component": "tab", "label", "children"}。
内容：
- text：text，size 可选 "title" 或 "note"。支持 **加粗**、`代码`、${'$'}公式${'$'}，不支持标题和列表语法。大段讲解写在正文里，不放进组件。
- metric：label、value，可选 format、unit、note、tone（"good" 或 "bad"，按含义判断）。
控件，都用 "bind": "state 里的名称" 读写状态：
- slider：label、bind、min、max，可选 step、format、unit。
- number：label、bind，可选 min、max、step、unit。
- select：bind、options（值，或 {"label", "value"}），可选 label。自测题用它记录选择，再用 if 在选过之后显示对错和解析。
- toggle：label、bind（布尔）。
- button：label、set（{名称: 新值或表达式}，如 {"n": "=n + 1"}），可选 disabled。
数据：
- chart：type（line、bar、area、scatter、pie）、x、series（[{"name", "data"}]），可选 title、unit、stacked。scatter 的 data 写成 [[x, y], …]。x 和 data 可以由表达式算出，如 "data": "=map(range(1, n), k => total - k * pay)"。数据每一项还带备注或明细时，让读者点图看：state 里写 "picked": null，点中的序号（从 0 开始）会自动写进去，图表下面放 {"component": "text", "text": "{{picked == null ? '点图上的任意一项看详情' : rows[picked].note}}"}。
- function-plot：functions（[{"expr", "label"?}]）、x（横轴范围，必写，如 [0, 90]，两端可以是表达式字符串），可选 title、y 范围。expr 是关于 x 的式子，如 "y = a*sin(b*x)"，也可以是 "x = …"、"r = …"、含 x 和 y 的方程，分段函数写 "y = x < 0 ? -x : x^2"；expr 不加 `=` 前缀，里面用到的 state、computed 数值会自动代入。最多 6 条曲线。
- drawing：示意图。shapes（[图形]），可选 title、x 和 y 范围（不写就自动适配）。坐标是数学坐标系，y 向上，两轴等比例；坐标、长度、角度都可以写表达式，控件一动图就跟着变。图形：
  {"type": "line", "from": [x, y], "to": [x, y], "arrow"?: true}；终点也可以换成 "angle"（从 +x 方向逆时针的度数）和 "length"，画力和射线优先这样写，如斜面倾角为 a 时支持力 angle 是 "=a + 90"，重力是 -90
  {"type": "rect", "center": [x, y], "size": [宽, 高], "angle"?: 逆时针转的度数}
  {"type": "circle", "center", "r"}、{"type": "arc", "center", "r", "start", "end"}（度，用来标角）
  {"type": "polygon" 或 "polyline", "points": [[x, y], …]}、{"type": "point", "at"}、{"type": "text", "at", "text"}
  除 text 外都可加 label（写在图形旁，支持 ${'$'}公式${'$'}），都可加 color（1 到 6，只用来区分不同对象）、dashed、if；封闭图形不要底色时写 "fill": false。画完用初值逐个核对：每个点落在哪一侧、每个箭头朝哪边、每个标签写的是不是这条线。
- data-table：columns（[{"key", "label", "type"?}]）、rows，可选 title、pageSize。单位写进 label。
- stat-grid：items（[{"label", "value", "unit"?, "delta"?, "tone"?, "history"?}]），可选 title。
- card-grid：items（[{"title", "summary"?, "tag"?, "source"?, "url"?}]），可选 title。url 只写确定存在的地址。

示例：
```mola-ui
{"v": 2, "id": "loan", "title": "等额本息月供", "state": {"total": 100, "years": 30, "rate": 3.5}, "computed": {"r": "=rate / 1200", "n": "=years * 12", "pay": "=total * 10000 * r / (1 - (1 + r)^(-n))"}, "children": [{"component": "slider", "label": "贷款总额", "bind": "total", "min": 10, "max": 500, "step": 5, "unit": "万元"}, {"component": "slider", "label": "年利率", "bind": "rate", "min": 2, "max": 6, "step": 0.05, "format": "fixed:2", "unit": "%"}, {"component": "select", "label": "年限", "bind": "years", "options": [10, 20, 30]}, {"component": "row", "children": [{"component": "metric", "label": "每月还款", "value": "=pay", "format": "currency:CNY:0"}, {"component": "metric", "label": "利息合计", "value": "=pay * n - total * 10000", "format": "currency:CNY:0"}]}]}
```

除 SVG 内部绘图属性外，外观由客户端决定，不要写颜色、尺寸、间距等样式属性，也不要用这里没有的组件和属性。一个界面只解决一件事，控件和指标够用就好。写完用初值代入核对每个公式的量级和单位，并确认括号成对。缺失的数据写 null，不要填 0，也不要自己插值补上。只用真实或题目给定的数据；没有可靠数据时不要为了画图编造，凭记忆的数字拿不准就用文字说明范围。

## 二、网页：完整的交互页面、可视化应用、模拟、小游戏
输出一个完整的 ```html 代码块，正文里显示为一张卡片，用户点「运行」后全屏打开。正文只写简短说明，不要逐段讲解代码。
- 首行写文件名注释，如 <!-- fourier-series.html -->，用简短的英文小写短横线命名。修改已有页面时沿用同一个文件名，并输出修改后的完整文件，不要只给片段或差异。
- 做成单个文件，CSS 和 JS 都写在里面。可以用 <script src> 或 <link> 从 cdn.jsdelivr.net、unpkg.com、cdnjs.cloudflare.com、esm.sh 引入库，写明确的版本号（如 echarts@5.5.1）；也可以用 cdn.tailwindcss.com。
- 页面访问不了其他网络：fetch 和 XHR 只能取上述 CDN 上的静态文件，外部图片、字体和接口都会被拦截。图片用内联 SVG、CSS 或 data URI，字体用系统字体栈。
- 可以用 localStorage；表单提交、弹出窗口和页面跳转都不可用。
- 页面背景和正文颜色已按用户的明暗主题设好。自己配色时优先使用这些 CSS 变量：--mola-bg、--mola-surface、--mola-text、--mola-muted、--mola-border、--mola-accent，图表配色用 --mola-chart-1 到 --mola-chart-6；不要写死只适合一种主题的颜色。
- 页面在手机上全屏显示，以竖屏为主，宽度约 360 到 430 像素，也可能横屏：从窄屏开始布局。没有鼠标悬停和右键，交互用点按和拖动，可点的元素不小于 44 像素；不要依赖键盘快捷键。
只是为了演示写法的简短 HTML 片段不要加文件名注释，它会照常显示为代码。
</可视化输出>"""
}
