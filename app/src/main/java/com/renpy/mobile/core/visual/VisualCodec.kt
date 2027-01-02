package com.renpy.mobile.core.visual

import com.renpy.mobile.core.extension.JsonLite

/**
 * VisualProject <-> JSON 编解码（复用现有 [JsonLite]，免引序列化库）。
 * 未知字段进 [extra] 透传；schemaVersion 高于当前支持版本时仍尽量解析已知字段。
 */
object VisualCodec {

    fun encode(project: VisualProject): String = JsonLite.stringify(toMap(project))

    fun decode(text: String): VisualProject = fromMap(JsonLite.parseObject(text))

    fun toMap(project: VisualProject): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        out.putAll(project.extra)
        out["schemaVersion"] = project.schemaVersion
        out["meta"] = linkedMapOf<String, Any?>("name" to project.name, "exportLayout" to "multi_file")
        out["graphs"] = project.graphs.map { graphToMap(it) }
        out["characters"] = project.characters.map { ch ->
            val m = LinkedHashMap<String, Any?>(ch.extra)
            m["id"] = ch.id; m["varName"] = ch.varName; m["name"] = ch.name
            if (ch.color.isNotEmpty()) m["color"] = ch.color
            m
        }
        out["images"] = project.images.map { img ->
            val m = LinkedHashMap<String, Any?>(img.extra)
            m["id"] = img.id; m["name"] = img.name; m["path"] = img.path
            m
        }
        out["variables"] = project.variables.map { v ->
            val m = LinkedHashMap<String, Any?>(v.extra)
            m["id"] = v.id; m["name"] = v.name
            m["defaultExpression"] = v.defaultExpression; m["isDefault"] = v.isDefault
            m
        }
        if (project.activeGraphId.isNotEmpty()) out["activeGraphId"] = project.activeGraphId
        return out
    }

    fun fromMap(map: Map<String, Any?>): VisualProject {
        val known = setOf("schemaVersion", "meta", "graphs", "characters", "images", "variables", "activeGraphId")
        val meta = map["meta"] as? Map<*, *>
        return VisualProject(
            schemaVersion = (map["schemaVersion"] as? Number)?.toInt() ?: 1,
            name = meta?.get("name") as? String ?: "",
            graphs = listOfMaps(map["graphs"]).map { graphFromMap(it) },
            characters = listOfMaps(map["characters"]).map { m ->
                VisualCharacter(
                    id = str(m, "id"), varName = str(m, "varName"), name = str(m, "name"),
                    color = str(m, "color"),
                    extra = extraOf(m, setOf("id", "varName", "name", "color")),
                )
            },
            images = listOfMaps(map["images"]).map { m ->
                VisualImageDef(
                    id = str(m, "id"), name = str(m, "name"), path = str(m, "path"),
                    extra = extraOf(m, setOf("id", "name", "path")),
                )
            },
            variables = listOfMaps(map["variables"]).map { m ->
                VisualVariable(
                    id = str(m, "id"), name = str(m, "name"),
                    defaultExpression = str(m, "defaultExpression").ifEmpty { "0" },
                    isDefault = m["isDefault"] as? Boolean ?: true,
                    extra = extraOf(m, setOf("id", "name", "defaultExpression", "isDefault")),
                )
            },
            activeGraphId = str(map, "activeGraphId"),
            extra = extraOf(map, known),
        )
    }

    private fun graphToMap(graph: VisualGraph): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>(graph.extra)
        m["id"] = graph.id
        m["label"] = graph.label
        m["nodes"] = graph.nodes.map { nodeToMap(it) }
        m["edges"] = graph.edges.map { e ->
            val em = LinkedHashMap<String, Any?>(e.extra)
            em["id"] = e.id; em["from"] = e.fromNodeId; em["to"] = e.toNodeId; em["port"] = e.port
            em
        }
        return m
    }

    private fun graphFromMap(map: Map<String, Any?>): VisualGraph = VisualGraph(
        id = str(map, "id"),
        label = str(map, "label"),
        nodes = listOfMaps(map["nodes"]).map { nodeFromMap(it) },
        edges = listOfMaps(map["edges"]).map { m ->
            VisualEdge(
                id = str(m, "id"),
                fromNodeId = str(m, "from").ifEmpty { str(m, "fromNodeId") },
                toNodeId = str(m, "to").ifEmpty { str(m, "toNodeId") },
                port = str(m, "port").ifEmpty { VisualEdge.PORT_NEXT },
                extra = extraOf(m, setOf("id", "from", "to", "fromNodeId", "toNodeId", "port")),
            )
        },
        extra = extraOf(map, setOf("id", "label", "nodes", "edges")),
    )

    private fun nodeToMap(node: VisualNode): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>(node.extra)
        m["id"] = node.id
        m["type"] = node.type.wire
        if (node.title.isNotEmpty()) m["title"] = node.title
        m["x"] = node.x
        m["y"] = node.y
        if (node.text.isNotEmpty()) m["text"] = node.text
        if (node.characterId.isNotEmpty()) m["dialogueCharacterId"] = node.characterId
        if (node.speaker.isNotEmpty()) m["dialogueSpeaker"] = node.speaker
        if (node.targetLabel.isNotEmpty()) m["targetLabel"] = node.targetLabel
        if (node.expression.isNotEmpty()) m["expression"] = node.expression
        if (node.valueExpression.isNotEmpty()) m["valueExpression"] = node.valueExpression
        if (node.imageName.isNotEmpty()) m["imageName"] = node.imageName
        if (node.atPosition.isNotEmpty()) m["imageAt"] = node.atPosition
        if (node.layer.isNotEmpty()) m["imageLayer"] = node.layer
        if (node.transition.isNotEmpty()) m["transition"] = node.transition
        if (node.menuPrompt.isNotEmpty()) m["menuPrompt"] = node.menuPrompt
        if (node.screenName.isNotEmpty()) m["screenName"] = node.screenName
        if (node.screenMode != "call") m["screenMode"] = node.screenMode
        if (node.note.isNotEmpty()) m["note"] = node.note
        if (node.menuChoices.isNotEmpty()) {
            m["menuChoices"] = node.menuChoices.map { c ->
                val cm = LinkedHashMap<String, Any?>(c.extra)
                cm["text"] = c.text
                if (c.condition.isNotEmpty()) cm["condition"] = c.condition
                cm
            }
        }
        return m
    }

    private fun nodeFromMap(map: Map<String, Any?>): VisualNode {
        val known = setOf(
            "id", "type", "title", "x", "y", "text", "dialogueCharacterId", "dialogueSpeaker",
            "targetLabel", "expression", "valueExpression", "imageName", "imageAt", "imageLayer",
            "transition", "menuPrompt", "menuChoices", "screenName", "screenMode", "note",
        )
        return VisualNode(
            id = str(map, "id"),
            type = VisualNodeType.fromWire(str(map, "type")),
            title = str(map, "title"),
            x = (map["x"] as? Number)?.toDouble() ?: 0.0,
            y = (map["y"] as? Number)?.toDouble() ?: 0.0,
            text = str(map, "text"),
            characterId = str(map, "dialogueCharacterId"),
            speaker = str(map, "dialogueSpeaker"),
            targetLabel = str(map, "targetLabel"),
            expression = str(map, "expression"),
            valueExpression = str(map, "valueExpression"),
            imageName = str(map, "imageName"),
            atPosition = str(map, "imageAt"),
            layer = str(map, "imageLayer"),
            transition = str(map, "transition"),
            menuPrompt = str(map, "menuPrompt"),
            screenName = str(map, "screenName"),
            screenMode = str(map, "screenMode").ifEmpty { "call" },
            note = str(map, "note"),
            menuChoices = listOfMaps(map["menuChoices"]).map { c ->
                VisualMenuChoice(
                    text = str(c, "text"),
                    condition = str(c, "condition"),
                    extra = extraOf(c, setOf("text", "condition")),
                )
            },
            extra = extraOf(map, known),
        )
    }

    private fun str(map: Map<String, Any?>, key: String): String = map[key] as? String ?: ""

    @Suppress("UNCHECKED_CAST")
    private fun listOfMaps(value: Any?): List<Map<String, Any?>> =
        (value as? List<*>)?.filterIsInstance<Map<String, Any?>>() ?: emptyList()

    private fun extraOf(map: Map<String, Any?>, known: Set<String>): Map<String, Any?> =
        map.filterKeys { it !in known }
}
