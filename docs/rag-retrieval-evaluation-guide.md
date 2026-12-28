# 我如何给自己的 RAG 检索做评测：一个学习者视角的实践记录

做购物导购 Agent 的过程中，我给商品检索接入了向量语义搜索（RAG 的"R"部分）。功能跑通之后，我遇到一个问题：**怎么证明它真的比原来的关键词搜索好？** 光靠人工抽几个例子看看"感觉还行"，心里不踏实。

说实话，一开始我连"评测该从哪下手"都不知道：检索评测到底看什么？有没有现成的套路？这属于我的知识盲区。很自然的，我先把问题丢给了 AI 助手——"RAG 的检索质量应该怎么评测？用什么指标？"它给我讲了一遍常见的评测思路和指标（也就是后文的 recall@5 和 MRR），我才有了大概的方向。

方向有了，我就动手写了一个 JUnit 测试，用同一份人工标注的评测集，让"语义检索"和"关键词搜索"两条链路同台跑分。这篇文章记录这个过程：评测集怎么来、指标怎么算、代码怎么写、结果怎么读。我是以学习者的身份写下这些，所以会把每个术语都讲清楚，希望能帮到同样刚接触 RAG 的朋友。

## 一、先说说我在评什么

我的导购 Agent 里，用户输入一句口语化的需求（比如"买给爸妈的实用礼物"），系统要去商品库里捞出候选商品。在这个项目里，我先后用了两种检索方式：

**第一种：关键词搜索（关键词 LIKE 匹配）。** 后端商品服务的 `searchByQuery` 方法，本质是一条 SQL：

```sql
WHERE title LIKE '%买给爸妈的实用礼物%'
   OR category LIKE '%买给爸妈的实用礼物%'
   OR brand LIKE '%买给爸妈的实用礼物%'
```

关键词搜索的做法，是把用户输入的**整句话**，去和商品标题/类目/品牌做子串匹配。

**第二种：语义检索（就是我说的 RAG 检索部分）。** 它分两阶段：

1. **向量召回**：先把每个商品用 embedding 模型转成一串数字（向量），存进 Redis 向量库。用户查询也转成向量，然后用"向量距离"去找最相近的商品。
2. **rerank 精排**：把召回的 20 个候选，和用户查询一起喂给 rerank 模型重新打分排序，取前 5 个返回。

> 术语解释：
> - **embedding**：把一段文本映射成高维数字向量的过程。语义相近的文本，向量在空间里距离也近。这是"语义搜索"能理解"换种说法"的底层原理。
> - **召回 / rerank**：召回是"先广撒网捞出候选"，rerank 是"再逐个精挑细选"。因为向量召回快但粗，rerank 准但慢，所以通常两阶段配合。

我想验证的就是：**在真实、口语化的查询上，语义检索的召回质量到底比关键词搜索好多少。** 为了不靠感觉说话，我需要一个评测集和几个量化指标。

## 二、评测集：人工标注 15 条真实查询

评测的第一步是准备"标准答案"（业内叫 **golden set / 金标集**）：一批查询，每个查询人工标出"哪些商品是真正相关的"。

我从自己的 mock 商品库里，挑了 15 条覆盖不同场景的查询，人工标注了对应商品。查询长这样（都是口语化、场景化的）：

```java
private static final List<EvalCase> CASES = List.of(
        new EvalCase("买给爸妈的实用礼物，能平时关注身体健康",
                List.of("ce191599", "7a28ff0f", "3f96b751", ...)),
        new EvalCase("长时间用电脑脖子酸，想热敷按摩一下颈椎",
                List.of("d293c0fe", "7a6fcad0")),
        new EvalCase("预算五百块以内，坐地铁听歌想安静一点",
                List.of("7d759ae9", "a67462e5", "c93b8644")),
        // ... 共 15 条
);
```

几个我实际踩过的细节：

- **金标用 8 位 id 前缀书写，不写全**。因为商品 id 是数据库生成的 UUID，太长且会变。测试运行前，先通过 REST 接口把全量商品目录拉下来（我的库有 400 多个商品），再把前缀解析成完整 UUID。这样金标既好维护，又不会因为 id 变动失效。
- **评测链路直接调用真实工具入口**。我测的不是"裸向量库"，而是 `ProductRagSearchTool.productRagSearch()`——也就是**模型实际会看到的那份返回**。这样评测结果才对应线上真实表现。
- **15 条虽然不多，但够用了**。初学者容易纠结"要不要标 1000 条"，我的经验是：先标 30 条以内的代表性查询，就能看出大问题。评测集可以慢慢加，关键是开始。

## 三、两个指标：recall@5 和 MRR

我最终用了两个指标：recall@5 和 MRR。这两个指标是 AI 助手先给我讲明白含义的，术语听着唬人，其实很好理解。这里我按自己终于想通的方式，重新讲一遍。

### recall@5（召回率）

**含义**：我返回的前 5 个结果里，命中了几个"标准答案里的商品"？命中越多越好。

公式（我代码里就是这么实现的）：

```
recall@5 = |top5 结果 ∩ 金标商品| / min(5, 金标商品数)
```

> 分母用 `min(5, 金标数)` 是个小细节：如果某个查询只标了 2 个相关商品，那 top5 最多也只能命中 2 个，分母用 5 会把分数压得不公平。所以取 `min(5, 金标数)`。

**类比**：老师划考试重点。真正会考的考点有 9 个，你划了 5 个，其中押中了 4 个。recall@5 就是"押中率"。它关心的是：**该捞的，我捞全了吗？漏没漏？**

### MRR（平均倒数排名，Mean Reciprocal Rank）

**含义**：第一个命中的结果，排在第几位？用它排名的倒数来衡量，越靠前分越高。

```
RR   = 1 / (第一个命中结果的名次)      未命中记 0
MRR  = 所有查询 RR 的平均值
```

**类比**：相亲。第 1 个就遇到合适的，得分 1/1 = 1.0；第 2 个才遇到，1/2 = 0.5；一个都没有，0 分。

**它关心的是**：用户最想要的那个结果，是不是就在最前面？注意它**只看第一个命中**，不管你后面还命中了几个。所以 recall 和 MRR 是一对搭档：一个看"全不全"，一个看"排得好不好、首屏准不准"。

## 四、测试代码：两条链路同台跑分

下面是项目里真实的测试类（节选了核心部分）。它是一个 Spring Boot 测试，所以能直接注入真实的检索工具。测试类的骨架是我和 AI 助手一起搭出来的——我把商品数据结构、检索工具入口、金标格式讲清楚，它给出一个能跑的样板，我再改成贴合项目的版本。

```java
@Slf4j
@SpringBootTest
class RagRecallEvalTest {

    private record EvalCase(String query, List<String> goldIdPrefixes) {}

    /** 与产品侧完全一致的工具入口，评估"模型实际看到什么" */
    private record ToolHit(String productId, Double rerankScore) {}

    @Value("${product.base-url}")
    private String productBaseUrl;

    @Autowired
    private ProductRagSearchTool ragSearchTool;

    @Autowired
    private ObjectMapper objectMapper;

    private static List<CatalogRow> catalog;   // 全量商品目录，@BeforeAll 拉取

    @Test
    void eval_semantic_vs_keyword_baseline() throws Exception {
        double semRecallSum = 0, semRrSum = 0, kwRecallSum = 0, kwRrSum = 0;

        for (EvalCase c : CASES) {
            Set<String> gold = resolveGold(c);          // 前缀解析成全量 UUID

            List<String> semIds = semanticTop5(c.query());   // 链路A: 语义检索
            List<String> kwIds  = keywordTop5(c.query());    // 链路B: 关键词 LIKE

            double semR = recallAt5(semIds, gold);
            double semM = reciprocalRank(semIds, gold);
            double kwR  = recallAt5(kwIds, gold);
            double kwM  = reciprocalRank(kwIds, gold);

            semRecallSum += semR;  semRrSum += semM;
            kwRecallSum += kwR;    kwRrSum += kwM;

            log.info(String.format("%-28s %8.2f %8.2f %8.2f %8.2f",
                    c.query(), semR, semM, kwR, kwM));
        }

        int n = CASES.size();
        log.info("语义链路   recall@5={} MRR={}", fmt(semRecallSum / n), fmt(semRrSum / n));
        log.info("关键词基线 recall@5={} MRR={}", fmt(kwRecallSum / n), fmt(kwRrSum / n));
        assertTrue(semRecallSum > kwRecallSum, "语义链路应超过关键词基线（否则 RAG 立项不成立）");
    }

    /** 链路A：真实调用语义检索工具 */
    private List<String> semanticTop5(String query) throws Exception {
        String json = ragSearchTool.productRagSearch(query, null, null);
        List<ToolHit> hits = objectMapper.readValue(json, objectMapper.getTypeFactory()
                .constructCollectionType(List.class, ToolHit.class));
        return hits.stream().map(ToolHit::productId).limit(5).toList();
    }

    /** 链路B：复刻服务端 LIKE '%q%' 语义 */
    private List<String> keywordTop5(String query) {
        String q = query.toLowerCase(Locale.ROOT);
        return catalog.stream()
                .filter(row -> row.title().toLowerCase(Locale.ROOT).contains(q)
                        || row.category().toLowerCase(Locale.ROOT).contains(q)
                        || row.brand().toLowerCase(Locale.ROOT).contains(q))
                .limit(5)
                .map(CatalogRow::id)
                .toList();
    }

    private double recallAt5(List<String> top5, Set<String> gold) {
        if (top5.isEmpty()) return 0;
        long hits = top5.stream().filter(gold::contains).count();
        return (double) hits / Math.min(5, gold.size());
    }

    private double reciprocalRank(List<String> ranked, Set<String> gold) {
        for (int i = 0; i < ranked.size(); i++) {
            if (gold.contains(ranked.get(i))) return 1.0 / (i + 1);
        }
        return 0;
    }
}
```

这段代码设计上有三个我比较满意的地方：

1. **两条链路用同一份金标、同一个打分函数**，公平对比，没有度量口径不一致的问题。
2. **关键词基线是"复刻"而不是"随便写"**。我特意让它和线上服务端 `searchByQuery` 的整串 `LIKE '%q%'` 语义完全一致，这样对比才是真实线上效果的对比，而不是我造了个稻草人打。
3. **加了断言**：`assertTrue(semRecallSum > kwRecallSum, "否则 RAG 立项不成立")`。这句断言其实是写给我自己看的——如果语义检索连关键词都打不过，那我这 RAG 就是白做。

## 五、跑出来的结果

这个测试手动跑（它会真实调用 embedding 和 rerank 接口，不适合放进 CI 常驻），15 条查询的总结果：

| 链路 | recall@5 | MRR |
|------|----------|-----|
| 语义检索（embedding 召回 → rerank 精排） | **0.818** | **0.883** |
| 关键词 LIKE 基线 | **0.000** | **0.000** |

关键词基线是 0，一开始我以为是代码写错了。查了日志才确认不是：**关键词链路整体 recall@5=0，意味着没有任何一条查询的 top5 里捞到过金标商品**。原因是整句话 `LIKE '%买给爸妈的实用礼物%'` 这个子串，在任何商品标题里都压根不存在。

这就是做这个评测给我的第一个"啊哈"时刻。

## 六、我怎么理解这组数字

### 为什么关键词是 0

用户的查询是**口语化场景描述**，商品标题是**规范化命名**。两者说的其实是一回事，但字面完全不同：

- 用户搜："预算五百块以内，坐地铁听歌想安静一点"
- 相关商品标题："XX 主动降噪蓝牙耳机 入耳式"

没有任何一个标题包含"坐地铁听歌"这几个字。关键词搜索只会做**字面匹配**，遇到"换个说法"就彻底失效——所以 recall 直接归零。

而向量检索把两段文本都映射成语义向量："坐地铁听歌想安静" 和 "降噪耳机" 在向量空间里离得很近，于是能捞回来。

### 为什么 0.818 而不是 1.0

还有约 18% 的召回缺口。去翻那些没捞全的查询，通常是**约束太复杂**，比如"预算五百块以内"还叠加了"坐地铁"场景——模型对"五百块以内"这种数字约束的语义编码未必准确。这个问题后来我用**硬过滤**缓解了一部分：检索时额外带 `category`/`maxPrice` 参数，先用结构化字段把明显不符的商品砍掉，再做向量召回。"300 以内"这种约束，交给 SQL 过滤比交给向量更稳。

### MRR 0.883 意味着什么

1 / 0.883 ≈ 1.13，也就是说**第一个相关商品平均出现在第 1 位附近**。这说明两阶段里的 rerank 起了作用：不仅捞得到，还基本都排在第一位——这对导购场景很重要，因为用户首屏就那几个位置。

### 一个局限我要老实说

这个评测只覆盖了 **15 条人工查询**，分数是这 15 条的平均。它足以证明"语义链路比关键词好"这个大方向，但不足以精确刻画系统的全貌。评测集是我后续要持续扩充的部分。

## 七、回头看，这套评测教会我什么

以学习者视角总结几条，给同样在做 RAG 的朋友：

1. **"能跑"和"能用"之间隔着一次评测。** 在跑测试之前，我对关键词搜索的失效毫无察觉——因为开发时我自己写的测试查询都是"带关键词的"，天然对 LIKE 友好。换成真实用户的口语化表达，直接 0 分。
2. **评测集一定要来自"用户会怎么说"，而不是"系统容易怎么匹配"。** 这是我这篇文章最想传递的一点。
3. **别只测最终答案。** RAG 的链路是"检索 → 生成"，如果检索没捞到正确商品，生成再强也只能胡说。把检索单独拎出来评，出问题时分得清锅在谁身上。
4. **指标不在多，会读就行。** recall 看漏没漏，MRR 看首屏准不准，两个指标配合已经能指导大部分优化。NDCG、precision 等更细的指标可以后面再补。
5. **金标可以"够用就好"，但要能持续加。** 从 15 条开始，跑出方向性结论，随着业务迭代不断补充边界 case，比一开始追求完美标注集更务实。
6. **AI 能补齐"怎么做"，但"做成什么样"得自己判断。** 这次全程我都在用 AI 助手：它讲清了指标含义、搭了测试骨架、帮我确认了"整串 LIKE 为什么必然 0 分"这类问题。但它不知道我的商品库里哪些商品对某条查询是真正相关的——金标只能我自己标；它也替不了我判断”为什么召回缺口是这 18%”、”该不该加价格硬过滤”。我的体会是：把 AI 当成随时能问的老师 + 结对写代码的搭档，但判断权始终留在自己手里。初学者不知道怎么做的时候大胆问，问明白之后，落地和取舍还是自己的事。

如果你也在做 RAG，强烈建议你找 30 条真实查询、人工标一下，跑一次召回率。你大概率也会遇到一个让你意外（之后又觉得合理）的数字。

---

*项目背景：一个用 Spring AI Alibaba 搭建的电商导购 Agent，检索链路为 Redis 向量库 embedding 召回 + rerank 精排两阶段。本文数据来自项目内 `RagRecallEvalTest` 的真实运行结果（15 条金标查询）：语义链路 recall@5=0.818 / MRR=0.883，关键词 LIKE 基线 recall@5=0 / MRR=0。*
