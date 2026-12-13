package com.alex.impresoravirtual.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Historial en SQLite (tickets con sus bytes crudos y registro de conexiones).
 * Se guarda el ticket crudo y se vuelve a interpretar al cargar, así el visor hexadecimal,
 * la exportación .bin y "repetir" siempre usan los bytes originales.
 */
class HistoryDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "history.db", null, 1), HistoryStore {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tickets(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, channel TEXT NOT NULL, " +
            "origin TEXT NOT NULL, cp TEXT NOT NULL, note TEXT, preview TEXT, size INTEGER NOT NULL, raw BLOB NOT NULL)")
        db.execSQL("CREATE TABLE conns(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, channel TEXT NOT NULL, " +
            "origin TEXT NOT NULL, event TEXT NOT NULL, bytes INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    private fun channelOf(s: String) = Channel.values().firstOrNull { it.name == s } ?: Channel.WIFI

    @Synchronized override fun saveTicket(t: NewTicket, time: Long): Long {
        val preview = t.items.filterIsInstance<TicketItem.Line>().map { it.text.trim() }.firstOrNull { it.isNotEmpty() }?.take(80) ?: ""
        val v = ContentValues().apply {
            put("time", time); put("channel", t.channel.name); put("origin", t.origin); put("cp", t.codePage)
            put("note", t.note); put("preview", preview); put("size", t.raw.size); put("raw", t.raw)
        }
        val db = writableDatabase
        val id = db.insert("tickets", null, v)
        db.execSQL("DELETE FROM tickets WHERE id NOT IN (SELECT id FROM tickets ORDER BY id DESC LIMIT 500)")
        return id
    }

    @Synchronized override fun saveConn(e: ConnEvent) {
        val v = ContentValues().apply {
            put("time", e.time); put("channel", e.channel.name); put("origin", e.origin); put("event", e.event); put("bytes", e.bytes)
        }
        val db = writableDatabase
        db.insert("conns", null, v)
        db.execSQL("DELETE FROM conns WHERE id NOT IN (SELECT id FROM conns ORDER BY id DESC LIMIT 500)")
    }

    @Synchronized override fun loadTickets(limit: Int): List<Ticket> {
        val out = ArrayList<Ticket>()
        readableDatabase.rawQuery("SELECT id,time,channel,origin,cp,note,raw FROM tickets ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                val raw = c.getBlob(6); val cp = c.getString(4)
                val ip = EscPosInterpreter(cp); ip.feed(raw); ip.finish()
                out.add(Ticket(c.getLong(0), c.getLong(1), channelOf(c.getString(2)), c.getString(3), ip.items.toList(), raw, cp,
                    if (c.isNull(5)) null else c.getString(5)))
            }
        }
        return out
    }

    @Synchronized override fun loadConns(limit: Int): List<ConnEvent> {
        val out = ArrayList<ConnEvent>()
        readableDatabase.rawQuery("SELECT time,channel,origin,event,bytes FROM conns ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) out.add(ConnEvent(c.getLong(0), channelOf(c.getString(1)), c.getString(2), c.getString(3), c.getInt(4)))
        }
        return out
    }

    @Synchronized override fun deleteTicket(id: Long) { writableDatabase.delete("tickets", "id=?", arrayOf(id.toString())) }
    @Synchronized override fun deleteAllTickets() { writableDatabase.delete("tickets", null, null) }
}
