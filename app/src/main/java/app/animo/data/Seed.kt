package app.animo.data

import android.content.Context

/** Carga (una sola vez) la lista de Diarias y Suplementos con sus máximos por día. */
object Seed {
    private data class Def(val name: String, val kind: String, val max: Int, val icon: String)

    private val DEFAULTS = listOf(
        Def("Vitaminas", Item.MED, 3, "💊"),
        Def("Magnesio", Item.MED, 3, "⭐"),
        Def("Litio", Item.MED, 4, "⚖️"),
        Def("Melatonina", Item.MED, 6, "🌙"),
        Def("Cafeína", Item.SUPP, 3, "☕"),
        Def("Metilfenidato", Item.SUPP, 3, "🎯"),
        Def("Armodafinilo", Item.SUPP, 3, "⚡"),
    )

    private val DEFAULTS_V3 = listOf(
        Def("Tabaco", Item.SUB, 10, "🚬"),
        Def("Porro", Item.SUB, 5, "🌿"),
        Def("Unidad", Item.SUB, 10, "🍺"),
        Def("Afectado", Item.SUB, 1, "😵‍💫"),
        Def("Caminata", Item.HAB, 3, "🚶"),
        Def("Ducha", Item.HAB, 2, "🚿"),
        Def("Sentarse a comer", Item.HAB, 4, "🍽️"),
        Def("Andrea", Item.HAB, 1, "🧹"),
    )

    suspend fun ensure(ctx: Context) {
        val prefs = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("seeded_v2", false)) {
            apply(ctx, DEFAULTS)
            prefs.edit().putBoolean("seeded_v2", true).apply()
        }
        if (!prefs.getBoolean("seeded_v3", false)) {
            apply(ctx, DEFAULTS_V3)
            prefs.edit().putBoolean("seeded_v3", true).apply()
        }
    }

    private suspend fun apply(ctx: Context, defs: List<Def>) {
        val dao = Db.dao(ctx)
        val existing = dao.allItems()
        for (d in defs) {
            val match = existing.firstOrNull { it.name.trim().equals(d.name, ignoreCase = true) }
            if (match != null) {
                dao.updateItem(match.copy(kind = d.kind, maxPerDay = d.max, icon = d.icon, active = true))
            } else {
                dao.insertItem(
                    Item(name = d.name, kind = d.kind, maxPerDay = d.max, icon = d.icon, createdDay = Time.today().toString())
                )
            }
        }
    }
}

/** Un toque: suma 1 y al pasar del máximo vuelve a 0. */
object Counter {
    suspend fun tap(ctx: Context, itemId: Long, day: String = Time.today().toString()): Double {
        val dao = Db.dao(ctx)
        val item = dao.item(itemId) ?: return 0.0
        val cur = dao.log(day, itemId)?.amount ?: 0.0
        val next = if (cur + 1 > item.maxPerDay) 0.0 else cur + 1
        dao.upsertLog(ItemLog(day, itemId, next))
        return next
    }
}
