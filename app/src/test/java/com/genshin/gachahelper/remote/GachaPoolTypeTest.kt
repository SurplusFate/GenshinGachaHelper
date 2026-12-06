package com.genshin.gachahelper.remote

import com.genshin.gachahelper.data.model.GachaType
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 集录祈愿池号映射测试。
 *
 * 背景（2026-12-06 真机实测）：`getGachaLog` 接口里集录池是 **500**，
 * 传 800 返回空列表；而本地入库 / 统计 / UIGF 统一用 800。
 * 这两套编号必须显式区分，否则集录池永远同步不到数据
 * （用户反馈「12-02 抽了 10 发，集录池没数据」）。
 */
class GachaPoolTypeTest {

    @Test
    fun `集录祈愿接口池号是 500 而入库池号是 800`() {
        assertEquals(800, GachaType.CHRONICLED.value)
        assertEquals(500, GachaType.CHRONICLED.apiValue)
    }

    @Test
    fun `其余池的接口池号与入库池号一致`() {
        val others = GachaType.entries.filter { it != GachaType.CHRONICLED }
        others.forEach { assertEquals(it.name, it.value, it.apiValue) }
    }

    @Test
    fun `接口返回 500 时反查得到集录祈愿`() {
        assertEquals(GachaType.CHRONICLED, GachaType.fromApiValue(500))
    }

    @Test
    fun `接口返回 800 时同样反查得到集录祈愿`() {
        // 兼容：万一上游哪天真的改成 800
        assertEquals(GachaType.CHRONICLED, GachaType.fromApiValue(800))
    }

    @Test
    fun `其他池按接口池号反查正常`() {
        assertEquals(GachaType.CHARACTER, GachaType.fromApiValue(301))
        assertEquals(GachaType.CHARACTER_2, GachaType.fromApiValue(400))
        assertEquals(GachaType.WEAPON, GachaType.fromApiValue(302))
        assertEquals(GachaType.STANDARD, GachaType.fromApiValue(200))
        assertEquals(GachaType.NOVICE, GachaType.fromApiValue(100))
    }

    @Test
    fun `响应里 gacha_type=500 的记录被归一成 800 入库`() {
        // 模拟一条集录池记录，走完整解析链路
        val json = """
            {"retcode":0,"message":"OK","data":{"list":[
              {"uid":"100681784","item_type":"角色","name":"伊法","time":"2026-12-02 00:04:20",
               "id":"2000000000000000001","gacha_type":"500","rank_type":"4","count":"1"},
              {"uid":"100681784","item_type":"武器","name":"黑缨枪","time":"2026-12-02 00:04:20",
               "id":"2000000000000000002","gacha_type":"500","rank_type":"3","count":"1"}
            ],"page":1,"size":20}}
        """.trimIndent()

        val result = GachaResponseParser().parseResponse(
            jsonString = json,
            accountId = 1L,
            // 同步时传的是接口池号 500
            poolType = GachaType.CHRONICLED.apiValue
        )

        val success = result as GachaResponseParser.ParseResult.Success
        assertEquals(2, success.records.size)
        // 关键断言：入库必须是 800，不能是 500
        success.records.forEach {
            assertEquals(GachaType.CHRONICLED.value, it.poolType)
        }
    }

    @Test
    fun `响应缺少 gacha_type 时按请求池号兜底并归一`() {
        val json = """
            {"retcode":0,"message":"OK","data":{"list":[
              {"uid":"100681784","item_type":"角色","name":"伊法","time":"2026-12-02 00:04:20",
               "id":"2000000000000000003","rank_type":"4","count":"1"}
            ],"page":1,"size":20}}
        """.trimIndent()

        val result = GachaResponseParser().parseResponse(
            jsonString = json,
            accountId = 1L,
            poolType = GachaType.CHRONICLED.apiValue
        )

        val success = result as GachaResponseParser.ParseResult.Success
        assertEquals(GachaType.CHRONICLED.value, success.records.single().poolType)
    }
}
