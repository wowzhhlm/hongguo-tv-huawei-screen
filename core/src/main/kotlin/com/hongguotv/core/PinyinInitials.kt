// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 中文标题拼音首字母计算与首字母缩写查询扩展。
 *
 * 服务端 `search/tab` / `incent_resource/suggestion` 支持全拼与首字母，但首字母索引只覆盖
 * 热门剧集：输入 `YXJ` 只返回「野心家」等，未收录「阴仙劫」；而 `yinxianjie` / `yinxj`
 * 都能精确命中「阴仙劫」。因此在客户端按音节扩展首字母（如 `YXJ` → `yinxj`、`yixj`…），
 * 再按标题真实拼音首字母筛选，补齐服务端缩写索引遗漏的剧集。
 *
 * 汉字首字母由 `zh_CN` 排序规则与同音边界字推断，避免内置整张汉字拼音表；
 * 仅用于排序与结果筛选，查询本身仍由服务端完成。
 */
internal object PinyinInitials {
    private val initials = "abcdefghjklmnopqrstwxyz"
    private val boundaries = charArrayOf('阿', '八', '擦', '搭', '蛾', '发', '噶', '哈', '击',
        '喀', '拉', '妈', '拿', '哦', '啪', '期', '然', '撒', '塌', '挖', '昔', '压', '匝')

    private val collator: Collator = Collator.getInstance(Locale.CHINA)
    private val cache = ConcurrentHashMap<Char, Char>()

    /** 普通话音节按声母分组，组内高频音节靠前，用于把首字母展开成服务端可识别的拼音前缀。 */
    private val syllablesByInitial: Map<Char, List<String>> = run {
        val table =
            "a=a,ai,an,ang,ao;" +
            "b=ba,bai,ban,bang,bao,bei,ben,beng,bi,bian,biao,bie,bin,bing,bo,bu;" +
            "c=ca,cai,can,cang,cao,ce,cen,ceng,cha,chai,chan,chang,chao,che,chen,cheng,chi,chong,chou,chu,chuan,chuang,chui,chun,chuo,ci,cong,cou,cu,cuan,cui,cun,cuo;" +
            "d=da,dai,dan,dang,dao,de,den,deng,di,dian,diao,die,ding,dong,dou,du,duan,dui,dun,duo;" +
            "e=e,ei,en,eng,er;" +
            "f=fa,fan,fang,fei,fen,feng,fo,fou,fu;" +
            "g=ga,gai,gan,gang,gao,ge,gen,geng,gong,gou,gu,guai,guan,guang,gui,gun,guo;" +
            "h=ha,hai,han,hang,hao,he,hei,hen,heng,hong,hou,hu,hua,huai,huan,huang,hui,hun,huo;" +
            "j=ji,jia,jian,jiang,jiao,jie,jin,jing,jiong,jiu,ju,juan,jue,jun;" +
            "k=ka,kai,kan,kang,kao,ke,ken,keng,kong,kou,ku,kua,kuai,kuan,kuang,kui,kun,kuo;" +
            "l=la,lai,lan,lang,lao,le,lei,leng,li,lian,liang,liao,lie,lin,ling,liu,long,lou,lu,luan,lue,lun,luo,lv;" +
            "m=ma,mai,man,mang,mao,me,mei,men,meng,mi,mian,miao,mie,min,ming,miu,mo,mou,mu;" +
            "n=na,nai,nan,nang,nao,ne,nei,nen,neng,ni,nian,niang,niao,nie,nin,ning,niu,nong,nu,nuan,nue,nuo,nv;" +
            "o=o,ou;" +
            "p=pa,pai,pan,pang,pao,pei,pen,peng,pi,pian,piao,pie,pin,ping,po,pou,pu;" +
            "q=qi,qia,qian,qiang,qiao,qie,qin,qing,qiong,qiu,qu,quan,que,qun;" +
            "r=ran,rang,rao,re,ren,reng,ri,rong,rou,ru,ruan,rui,run,ruo;" +
            "s=sa,sai,san,sang,sao,se,sen,seng,sha,shan,shang,shao,she,shen,sheng,shi,shou,shu,shua,shuai,shuan,shuang,shui,shun,shuo,si,song,sou,su,suan,sui,sun,suo;" +
            "t=ta,tai,tan,tang,tao,te,teng,ti,tian,tiao,tie,ting,tong,tou,tu,tuan,tui,tun,tuo;" +
            "w=wa,wai,wan,wang,wei,wen,weng,wo,wu;" +
            "x=xian,xi,xin,xing,xiao,xu,xue,xiang,xie,xiong,xiu,xia,xuan,xun;" +
            "y=yin,yi,yan,yang,yao,yu,yue,ye,you,yong,yun,yuan,ying,ya,yo;" +
            "z=zhi,zhong,zhou,zhu,zai,zan,zang,zao,ze,zeng,zha,zhan,zhang,zhao,zhe,zhen,zheng,zi,zong,zou,zu,zuan,zui,zun,zuo,za"
        table.split(';').associate { entry ->
            val (key, values) = entry.split('=', limit = 2)
            key.first() to values.split(',')
        }
    }

    fun isInitialsQuery(value: String): Boolean {
        val clean = value.trim()
        return clean.length in 2..6 && clean.all { it in 'a'..'z' || it in 'A'..'Z' }
    }

    /** 展开首字母查询：首声母展开为常见音节，其余字母保持缩写，如 `YXJ` → `yinxj`、`yixj`… */
    fun expansions(query: String, limit: Int = 18): List<String> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        val rest = q.drop(1)
        return syllablesByInitial[q.first()].orEmpty().take(limit).map { it + rest }.distinct()
    }

    /** 标题拼音首字母（拉丁字母与数字原样保留），如「阴仙劫」→ `YXJ`。 */
    fun of(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }
            .map { initialOf(it) }
            .joinToString("")
            .uppercase(Locale.ROOT)

    /** 按首字母命中程度排序：完全相等优先，其次前缀命中，其余保持原顺序。 */
    fun rank(items: List<Series>, keyword: String): List<Series> {
        val query = of(keyword)
        if (query.isEmpty()) return items
        return items.sortedWith(
            compareBy<Series> { item ->
                val initials = of(item.title)
                when {
                    initials == query -> 0
                    initials.startsWith(query) -> 1
                    else -> 2
                }
            },
        )
    }

    private fun initialOf(char: Char): Char = cache.getOrPut(char) {
        when {
            char in 'a'..'z' -> char
            char in '0'..'9' -> char
            else -> {
                var hit = boundaries[0]
                for (i in boundaries.indices) {
                    // Collator 比较需传入 String，避免单字符代理项问题。
                    if (collator.compare(char.toString(), boundaries[i].toString()) >= 0)
                        hit = boundaries[i]
                }
                initials[boundaries.indexOf(hit)]
            }
        }
    }
}
