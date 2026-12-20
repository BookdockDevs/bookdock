import SwiftUI

/// Renders a provider or model brand icon using the bundled vector assets,
/// matching the resolution rules in Web's `aiBrandIcons.ts`.
struct AIBrandIcon: View {
    private struct BrandRule {
        let assetName: String
        let pattern: String
        let monochrome: Bool
    }

    private static let rules: [BrandRule] = [
        BrandRule(assetName: "ai-azure", pattern: #"azure"#, monochrome: false),
        BrandRule(assetName: "ai-openai", pattern: #"openai|gpt(?:-|\s|$)|\bo[1-9](?:-|\s|$)"#, monochrome: true),
        BrandRule(assetName: "ai-gemini-color", pattern: #"gemini"#, monochrome: false),
        BrandRule(assetName: "ai-claude-color", pattern: #"claude"#, monochrome: false),
        BrandRule(assetName: "ai-anthropic", pattern: #"anthropic"#, monochrome: true),
        BrandRule(assetName: "ai-deepseek-color", pattern: #"deepseek"#, monochrome: false),
        BrandRule(assetName: "ai-qwen-color", pattern: #"qwen|qwq|qvq|dashscope"#, monochrome: false),
        BrandRule(assetName: "ai-doubao-color", pattern: #"doubao|豆包"#, monochrome: false),
        BrandRule(assetName: "ai-zhipu-color", pattern: #"zhipu|智谱|glm"#, monochrome: false),
        BrandRule(assetName: "ai-kimi-color", pattern: #"kimi|moonshot|月之暗面"#, monochrome: false),
        BrandRule(assetName: "ai-lmstudio", pattern: #"lm\s*studio|lmstudio"#, monochrome: true),
        BrandRule(assetName: "ai-openrouter", pattern: #"openrouter"#, monochrome: true),
        BrandRule(assetName: "ai-siliconflow-color", pattern: #"siliconflow|silicon cloud|硅基"#, monochrome: false),
        BrandRule(assetName: "ai-minimax-color", pattern: #"minimax|mini max"#, monochrome: false),
        BrandRule(assetName: "ai-mimo", pattern: #"mimo|xiaomi|小米"#, monochrome: true),
        BrandRule(assetName: "ai-ollama", pattern: #"ollama"#, monochrome: true),
        BrandRule(assetName: "ai-mistral-color", pattern: #"mistral"#, monochrome: false),
        BrandRule(assetName: "ai-alibabacloud", pattern: #"alibaba|aliyun|百炼"#, monochrome: false),
        BrandRule(assetName: "ai-volcengine", pattern: #"volcengine|火山"#, monochrome: false),
    ]

    let name: String?
    var modelID: String? = nil
    var provider: String? = nil
    var size: CGFloat = 28

    private var candidateStrings: [String] {
        // When rendering a specific model row, avoid stamping a generic "openai" compatible
        // provider logo onto unrelated model families (e.g. step-3.7-flash).
        let isModelRow = (modelID?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
        let includeProvider = !(isModelRow && provider?.lowercased() == "openai")
        return [name, modelID, includeProvider ? provider : nil]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    private var resolvedRule: BrandRule? {
        for value in candidateStrings {
            for rule in Self.rules {
                if value.range(of: rule.pattern, options: [.regularExpression, .caseInsensitive]) != nil {
                    return rule
                }
            }
        }
        return nil
    }

    private var fallbackMonogram: String {
        let base = candidateStrings.first ?? "AI"
        let words = base.split(whereSeparator: { $0.isWhitespace || $0 == "/" || $0 == "_" || $0 == "-" })
        if words.count > 1, let first = words[0].first, let second = words[1].first {
            return "\(first)\(second)".uppercased()
        }
        return String(base.prefix(2)).uppercased()
    }

    var body: some View {
        ZStack {
            Circle()
                .fill(Color(.secondarySystemFill))
            if let rule = resolvedRule {
                Image(rule.assetName)
                    .resizable()
                    .renderingMode(rule.monochrome ? .template : .original)
                    .scaledToFit()
                    .foregroundStyle(.primary)
                    .padding(size * 0.16)
            } else {
                Text(fallbackMonogram)
                    .font(.system(size: max(9, size * 0.36), weight: .semibold))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}
