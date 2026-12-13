package kz.uralsk.citymap.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kz.uralsk.citymap.RouteEngine
import kz.uralsk.citymap.UserReview
import org.json.JSONArray
import org.json.JSONObject

internal data class UserRecord(
    val id: String,
    val name: String,
    val email: String,
    val passwordHash: String,
    val passwordSalt: String,
    val integrityMac: String,
    val failedAttempts: Int,
    val lockedUntil: Long,
    val createdAt: Long,
    val lastLoginAt: Long,
)

/**
 * Локальная база данных SQLite для полностью автономной и безопасной работы приложения:
 * хранит зарегистрированных пользователей (хеши PBKDF2 + защита от перебора), активные сессии,
 * каталог мест Уральска (включая кэш объектов 2ГИС), избранное, отзывы авторизованных пользователей,
 * кэш отзывов 2ГИС и готовые прогулочные маршруты.
 */
internal class CityGuideDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE users (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                email TEXT NOT NULL UNIQUE COLLATE NOCASE,
                password_hash TEXT NOT NULL,
                password_salt TEXT NOT NULL,
                integrity_mac TEXT NOT NULL DEFAULT '',
                failed_attempts INTEGER NOT NULL DEFAULT 0,
                locked_until INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                last_login_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE UNIQUE INDEX idx_users_email ON users(email COLLATE NOCASE)")

        db.execSQL(
            """
            CREATE TABLE sessions (
                token_hash TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_sessions_user ON sessions(user_id)")

        db.execSQL(
            """
            CREATE TABLE places (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                category TEXT NOT NULL,
                lat REAL NOT NULL,
                lon REAL NOT NULL,
                address TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                rating REAL,
                review_count INTEGER NOT NULL DEFAULT 0,
                total_reviews INTEGER NOT NULL DEFAULT 0,
                reviews_url TEXT,
                work_hours TEXT NOT NULL DEFAULT '',
                phone TEXT NOT NULL DEFAULT '',
                is_open_now INTEGER,
                price_level TEXT NOT NULL DEFAULT 'MEDIUM',
                estimated_cost TEXT NOT NULL DEFAULT '',
                source TEXT NOT NULL DEFAULT 'osm',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_places_category ON places(category)")

        db.execSQL(
            """
            CREATE TABLE favorites (
                place_id TEXT PRIMARY KEY,
                added_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE user_reviews (
                id TEXT PRIMARY KEY,
                place_id TEXT NOT NULL,
                place_name TEXT NOT NULL,
                user_id TEXT NOT NULL DEFAULT '',
                author_name TEXT NOT NULL DEFAULT '',
                rating INTEGER NOT NULL,
                text TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_user_reviews_place ON user_reviews(place_id)")
        db.execSQL("CREATE INDEX idx_user_reviews_user ON user_reviews(user_id)")

        db.execSQL(
            """
            CREATE TABLE dgis_reviews (
                id TEXT PRIMARY KEY,
                place_id TEXT NOT NULL,
                author_name TEXT NOT NULL,
                rating INTEGER NOT NULL,
                text TEXT NOT NULL DEFAULT '',
                date_label TEXT NOT NULL DEFAULT '',
                official_answer TEXT,
                branch_rating REAL,
                reviews_count INTEGER NOT NULL DEFAULT 0,
                cached_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_dgis_reviews_place ON dgis_reviews(place_id)")

        db.execSQL(
            """
            CREATE TABLE walks (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                stops TEXT NOT NULL,
                distance_m INTEGER NOT NULL,
                duration_min INTEGER NOT NULL,
                waypoints_json TEXT NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS users (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    email TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    password_hash TEXT NOT NULL,
                    password_salt TEXT NOT NULL,
                    integrity_mac TEXT NOT NULL DEFAULT '',
                    failed_attempts INTEGER NOT NULL DEFAULT 0,
                    locked_until INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    last_login_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email ON users(email COLLATE NOCASE)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sessions (
                    token_hash TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL,
                    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id)")

            val hasUserIdColumn = db.rawQuery("PRAGMA table_info(user_reviews)", null).use { cursor ->
                var found = false
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0 && cursor.getString(nameIdx) == "user_id") {
                        found = true
                        break
                    }
                }
                found
            }
            if (!hasUserIdColumn) {
                db.execSQL("ALTER TABLE user_reviews ADD COLUMN user_id TEXT NOT NULL DEFAULT ''")
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_user_reviews_place ON user_reviews(place_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_user_reviews_user ON user_reviews(user_id)")
            // Удаляем старые анонимные/гостевые отзывы без зарегистрированного аккаунта
            db.delete("user_reviews", "user_id = ''", null)
        }
    }

    // === Registered Users & Sessions ===

    @Synchronized
    fun countUsers(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM users", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    @Synchronized
    fun insertUser(user: UserRecord): Boolean {
        val cv = ContentValues().apply {
            put("id", user.id)
            put("name", user.name)
            put("email", user.email.trim().lowercase())
            put("password_hash", user.passwordHash)
            put("password_salt", user.passwordSalt)
            put("integrity_mac", user.integrityMac)
            put("failed_attempts", user.failedAttempts)
            put("locked_until", user.lockedUntil)
            put("created_at", user.createdAt)
            put("last_login_at", user.lastLoginAt)
        }
        return writableDatabase.insertWithOnConflict("users", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    @Synchronized
    fun findUserByEmail(email: String): UserRecord? {
        val clean = email.trim().lowercase()
        readableDatabase.rawQuery(
            "SELECT * FROM users WHERE email = ? COLLATE NOCASE LIMIT 1",
            arrayOf(clean),
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toUserRecord() else null
        }
    }

    @Synchronized
    fun findUserById(id: String): UserRecord? {
        readableDatabase.rawQuery(
            "SELECT * FROM users WHERE id = ? LIMIT 1",
            arrayOf(id),
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toUserRecord() else null
        }
    }

    @Synchronized
    fun updateUserName(userId: String, newName: String, integrityMac: String) {
        val cv = ContentValues().apply {
            put("name", newName)
            put("integrity_mac", integrityMac)
        }
        writableDatabase.update("users", cv, "id = ?", arrayOf(userId))
        val reviewCv = ContentValues().apply { put("author_name", newName) }
        writableDatabase.update("user_reviews", reviewCv, "user_id = ?", arrayOf(userId))
    }

    @Synchronized
    fun recordLoginFailure(userId: String, failedAttempts: Int, lockedUntil: Long) {
        val cv = ContentValues().apply {
            put("failed_attempts", failedAttempts)
            put("locked_until", lockedUntil)
        }
        writableDatabase.update("users", cv, "id = ?", arrayOf(userId))
    }

    @Synchronized
    fun recordLoginSuccess(userId: String, now: Long) {
        val cv = ContentValues().apply {
            put("failed_attempts", 0)
            put("locked_until", 0L)
            put("last_login_at", now)
        }
        writableDatabase.update("users", cv, "id = ?", arrayOf(userId))
    }

    @Synchronized
    fun createSession(tokenHash: String, userId: String, createdAt: Long, expiresAt: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("sessions", "expires_at < ?", arrayOf(createdAt.toString()))
            val cv = ContentValues().apply {
                put("token_hash", tokenHash)
                put("user_id", userId)
                put("created_at", createdAt)
                put("expires_at", expiresAt)
            }
            db.insertWithOnConflict("sessions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun findValidSessionUserId(tokenHash: String, now: Long): String? {
        readableDatabase.rawQuery(
            "SELECT user_id FROM sessions WHERE token_hash = ? AND expires_at > ? LIMIT 1",
            arrayOf(tokenHash, now.toString()),
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    @Synchronized
    fun deleteSession(tokenHash: String) {
        writableDatabase.delete("sessions", "token_hash = ?", arrayOf(tokenHash))
    }

    @Synchronized
    fun deleteSessionsForUser(userId: String) {
        writableDatabase.delete("sessions", "user_id = ?", arrayOf(userId))
    }

    private fun Cursor.toUserRecord(): UserRecord {
        return UserRecord(
            id = getString(getColumnIndexOrThrow("id")),
            name = getString(getColumnIndexOrThrow("name")),
            email = getString(getColumnIndexOrThrow("email")),
            passwordHash = getString(getColumnIndexOrThrow("password_hash")),
            passwordSalt = getString(getColumnIndexOrThrow("password_salt")),
            integrityMac = getString(getColumnIndexOrThrow("integrity_mac")),
            failedAttempts = getInt(getColumnIndexOrThrow("failed_attempts")),
            lockedUntil = getLong(getColumnIndexOrThrow("locked_until")),
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            lastLoginAt = getLong(getColumnIndexOrThrow("last_login_at")),
        )
    }

    @Synchronized
    fun countPlaces(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM places", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    @Synchronized
    fun countCachedDgisReviews(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM dgis_reviews", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    @Synchronized
    fun seedPlacesIfNeeded(places: List<Place>) {
        if (places.isEmpty() || countPlaces() > 0) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (rawPlace in places) {
                val place = rawPlace.withInferredPrice()
                db.insertWithOnConflict(
                    "places",
                    null,
                    place.toContentValues("osm", now),
                    SQLiteDatabase.CONFLICT_IGNORE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun seedWalksIfNeeded() {
        val existing = readableDatabase.rawQuery("SELECT COUNT(*) FROM walks", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        if (existing > 0) return

        val defaults = listOf(
            Triple("CENTER", "Прогулка по центру", "Краеведческий музей → Площадь Абая → Музей Пушкина") to
                Triple(2400, 35, RouteEngine.centerWalkWaypoints),
            Triple("PARK", "Прогулка в парке", "Парк им. Кирова → Центральная аллея → Набережная Чагана") to
                Triple(1200, 20, RouteEngine.parkWalkWaypoints),
            Triple("EMBANKMENT", "Набережная Урала", "Парк Кирова → Михайло-Архангельский собор → Набережная Урала") to
                Triple(2100, 28, RouteEngine.embankmentWalkWaypoints),
        )
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((meta, details) in defaults) {
                val (id, title, stops) = meta
                val (distanceM, durationMin, waypoints) = details
                val arr = JSONArray()
                for (pt in waypoints) {
                    arr.put(
                        JSONObject().apply {
                            put("lat", pt.latitude.value)
                            put("lon", pt.longitude.value)
                        },
                    )
                }
                val cv = ContentValues().apply {
                    put("id", id)
                    put("title", title)
                    put("stops", stops)
                    put("distance_m", distanceM)
                    put("duration_min", durationMin)
                    put("waypoints_json", arr.toString())
                }
                db.insertWithOnConflict("walks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun upsertPlace(place: Place, source: String = "2gis") {
        val enriched = place.withInferredPrice()
        writableDatabase.insertWithOnConflict(
            "places",
            null,
            enriched.toContentValues(source, System.currentTimeMillis()),
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    @Synchronized
    fun upsertPlaces(places: List<Place>, source: String = "2gis") {
        if (places.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (rawPlace in places) {
                val enriched = rawPlace.withInferredPrice()
                db.insertWithOnConflict(
                    "places",
                    null,
                    enriched.toContentValues(source, now),
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun getPlaceById(id: String): Place? {
        readableDatabase.rawQuery("SELECT * FROM places WHERE id = ? LIMIT 1", arrayOf(id)).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toPlace() else null
        }
    }

    @Synchronized
    fun getPlacesByIds(ids: Collection<String>): List<Place> {
        if (ids.isEmpty()) return emptyList()
        val placeholders = ids.joinToString(",") { "?" }
        val result = ArrayList<Place>(ids.size)
        readableDatabase.rawQuery(
            "SELECT * FROM places WHERE id IN ($placeholders)",
            ids.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toPlace())
            }
        }
        return result
    }

    @Synchronized
    fun searchPlaces(query: String, category: PlaceCategory?): List<Place> {
        val text = query.trim().lowercase()
        val sql = if (category != null) {
            "SELECT * FROM places WHERE category = ? ORDER BY CASE WHEN source = '2gis' THEN 0 ELSE 1 END, rating DESC, name ASC"
        } else {
            "SELECT * FROM places ORDER BY CASE WHEN source = '2gis' THEN 0 ELSE 1 END, rating DESC, name ASC"
        }
        val args = if (category != null) arrayOf(category.name) else null
        val matched = ArrayList<Place>()
        readableDatabase.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                val place = cursor.toPlace()
                val textMatch = text.isEmpty() ||
                    place.name.lowercase().contains(text) ||
                    place.address.lowercase().contains(text) ||
                    place.description.lowercase().contains(text) ||
                    place.estimatedCost.lowercase().contains(text)
                if (textMatch) {
                    matched.add(place)
                }
            }
        }
        if (text.isEmpty() && category == null) {
            return PlaceCategory.entries
                .filter { it != PlaceCategory.OTHER }
                .flatMap { cat -> matched.filter { it.category == cat }.take(15) }
        }
        return matched.take(80)
    }

    @Synchronized
    fun findNearestPlace(lat: Double, lon: Double, maxDistanceMeters: Int = 220): Place? {
        val latDelta = 0.004
        val lonDelta = 0.006
        var best: Place? = null
        var bestDist = Int.MAX_VALUE
        readableDatabase.rawQuery(
            "SELECT * FROM places WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
            arrayOf(
                (lat - latDelta).toString(),
                (lat + latDelta).toString(),
                (lon - lonDelta).toString(),
                (lon + lonDelta).toString(),
            ),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val place = cursor.toPlace()
                val d = RouteEngine.distanceMeters(lat, lon, place.latitude, place.longitude)
                if (d < bestDist && d <= maxDistanceMeters) {
                    bestDist = d
                    best = place
                }
            }
        }
        return best
    }

    // === Favorites ===

    @Synchronized
    fun getFavoritePlaces(): List<Place> {
        val result = ArrayList<Place>()
        readableDatabase.rawQuery(
            """
            SELECT p.* FROM places p
            INNER JOIN favorites f ON p.id = f.place_id
            ORDER BY p.name COLLATE NOCASE ASC
            """.trimIndent(),
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toPlace())
            }
        }
        return result
    }

    @Synchronized
    fun addFavorite(place: Place) {
        val enriched = place.withInferredPrice()
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "places",
                null,
                enriched.toContentValues(if (enriched.id.all(Char::isDigit)) "2gis" else "osm", now),
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            val cv = ContentValues().apply {
                put("place_id", enriched.id)
                put("added_at", now)
            }
            db.insertWithOnConflict("favorites", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun removeFavorite(placeId: String) {
        writableDatabase.delete("favorites", "place_id = ?", arrayOf(placeId))
    }

    @Synchronized
    fun migrateFavoritesIfEmpty(legacy: List<Place>) {
        if (legacy.isEmpty()) return
        val count = readableDatabase.rawQuery("SELECT COUNT(*) FROM favorites", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        if (count > 0) return
        for (place in legacy) {
            addFavorite(place)
        }
    }

    // === User reviews (strictly registered users only) ===

    @Synchronized
    fun getUserReviews(): List<UserReview> {
        val result = ArrayList<UserReview>()
        readableDatabase.rawQuery(
            "SELECT * FROM user_reviews WHERE user_id != '' ORDER BY created_at DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    UserReview(
                        id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                        placeId = cursor.getString(cursor.getColumnIndexOrThrow("place_id")),
                        placeName = cursor.getString(cursor.getColumnIndexOrThrow("place_name")),
                        userId = cursor.getString(cursor.getColumnIndexOrThrow("user_id")),
                        authorName = cursor.getString(cursor.getColumnIndexOrThrow("author_name")),
                        rating = cursor.getInt(cursor.getColumnIndexOrThrow("rating")).coerceIn(1, 5),
                        text = cursor.getString(cursor.getColumnIndexOrThrow("text")),
                        createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                    ),
                )
            }
        }
        return result
    }

    @Synchronized
    fun insertUserReview(review: UserReview): Boolean {
        if (review.userId.isBlank()) return false
        val cv = ContentValues().apply {
            put("id", review.id)
            put("place_id", review.placeId)
            put("place_name", review.placeName)
            put("user_id", review.userId)
            put("author_name", review.authorName)
            put("rating", review.rating.coerceIn(1, 5))
            put("text", review.text)
            put("created_at", review.createdAt)
        }
        return writableDatabase.insertWithOnConflict("user_reviews", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    @Synchronized
    fun deleteUserReviewByOwner(id: String, userId: String): Boolean {
        if (userId.isBlank()) return false
        return writableDatabase.delete(
            "user_reviews",
            "id = ? AND user_id = ?",
            arrayOf(id, userId),
        ) > 0
    }

    @Synchronized
    fun purgeGuestReviews(): Int {
        return writableDatabase.delete("user_reviews", "user_id = ''", null)
    }

    // === Cached 2GIS reviews ===

    @Synchronized
    fun saveDgisReviews(placeId: String, result: DgisReviewsResult) {
        if (result.reviews.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (review in result.reviews) {
                val cv = ContentValues().apply {
                    put("id", "${placeId}_${review.id}")
                    put("place_id", placeId)
                    put("author_name", review.authorName)
                    put("rating", review.rating)
                    put("text", review.text)
                    put("date_label", review.dateLabel)
                    if (review.officialAnswer != null) put("official_answer", review.officialAnswer) else putNull("official_answer")
                    if (result.rating != null) put("branch_rating", result.rating.toDouble()) else putNull("branch_rating")
                    put("reviews_count", result.reviewsCount)
                    put("cached_at", now)
                }
                db.insertWithOnConflict("dgis_reviews", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun loadDgisReviews(placeId: String): DgisReviewsResult? {
        val items = ArrayList<DgisReview>()
        var rating: Float? = null
        var reviewsCount = 0
        readableDatabase.rawQuery(
            "SELECT * FROM dgis_reviews WHERE place_id = ? ORDER BY cached_at DESC",
            arrayOf(placeId),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rawId = cursor.getString(cursor.getColumnIndexOrThrow("id"))
                val cleanId = rawId.removePrefix("${placeId}_")
                val answerIdx = cursor.getColumnIndexOrThrow("official_answer")
                val ratingIdx = cursor.getColumnIndexOrThrow("branch_rating")
                if (rating == null && !cursor.isNull(ratingIdx)) {
                    rating = cursor.getDouble(ratingIdx).toFloat()
                }
                reviewsCount = maxOf(reviewsCount, cursor.getInt(cursor.getColumnIndexOrThrow("reviews_count")))
                items.add(
                    DgisReview(
                        id = cleanId,
                        authorName = cursor.getString(cursor.getColumnIndexOrThrow("author_name")),
                        rating = cursor.getInt(cursor.getColumnIndexOrThrow("rating")),
                        text = cursor.getString(cursor.getColumnIndexOrThrow("text")),
                        dateLabel = cursor.getString(cursor.getColumnIndexOrThrow("date_label")),
                        officialAnswer = if (cursor.isNull(answerIdx)) null else cursor.getString(answerIdx),
                    ),
                )
            }
        }
        if (items.isEmpty()) return null
        return DgisReviewsResult(
            rating = rating,
            reviewsCount = maxOf(reviewsCount, items.size),
            reviews = items,
            nextLink = null,
        )
    }

    /**
     * Ищет по текстам пользовательских отзывов (user_reviews) и кэшированных отзывов 2ГИС (dgis_reviews).
     * Возвращает карту placeId -> лучшая найденная цитата отзыва.
     */
    @Synchronized
    fun searchReviewsByQuery(query: String): Map<String, ReviewSnippetMatch> {
        val tokens = ReviewSearchMatcher.extractTokens(query)
        if (tokens.isEmpty()) return emptyMap()
        val bestByPlace = LinkedHashMap<String, ReviewSnippetMatch>()

        fun consider(placeId: String, text: String, rating: Int, bonus: Int) {
            val hit = ReviewSearchMatcher.matchText(text, tokens) ?: return
            val weighted = hit.copy(score = hit.score + bonus + rating)
            val prev = bestByPlace[placeId]
            if (prev == null || weighted.score > prev.score) {
                bestByPlace[placeId] = weighted
            }
        }

        readableDatabase.rawQuery(
            "SELECT place_id, text, rating FROM user_reviews WHERE user_id != '' AND text != ''",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                consider(
                    placeId = cursor.getString(0),
                    text = cursor.getString(1),
                    rating = cursor.getInt(2),
                    bonus = 3,
                )
            }
        }

        readableDatabase.rawQuery(
            "SELECT place_id, text, rating FROM dgis_reviews WHERE text != ''",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                consider(
                    placeId = cursor.getString(0),
                    text = cursor.getString(1),
                    rating = cursor.getInt(2),
                    bonus = 1,
                )
            }
        }

        return bestByPlace
    }

    private fun Place.toContentValues(source: String, timestamp: Long): ContentValues {
        return ContentValues().apply {
            put("id", id)
            put("name", name)
            put("category", category.name)
            put("lat", latitude)
            put("lon", longitude)
            put("address", address)
            put("description", description)
            if (rating != null) put("rating", rating.toDouble()) else putNull("rating")
            put("review_count", reviewCount)
            put("total_reviews", totalReviews)
            if (reviewsUrl != null) put("reviews_url", reviewsUrl) else putNull("reviews_url")
            put("work_hours", workHours)
            put("phone", phone)
            if (isOpenNow != null) put("is_open_now", if (isOpenNow) 1 else 0) else putNull("is_open_now")
            put("price_level", priceLevel.name)
            put("estimated_cost", estimatedCost)
            put("source", source)
            put("updated_at", timestamp)
        }
    }

    private fun Cursor.toPlace(): Place {
        val catName = getString(getColumnIndexOrThrow("category"))
        val category = PlaceCategory.entries.firstOrNull { it.name == catName } ?: PlaceCategory.OTHER
        val priceName = getString(getColumnIndexOrThrow("price_level"))
        val priceLevel = PriceLevel.entries.firstOrNull { it.name == priceName } ?: PriceLevel.MEDIUM
        val ratingIdx = getColumnIndexOrThrow("rating")
        val reviewsUrlIdx = getColumnIndexOrThrow("reviews_url")
        val openIdx = getColumnIndexOrThrow("is_open_now")
        return Place(
            id = getString(getColumnIndexOrThrow("id")),
            name = getString(getColumnIndexOrThrow("name")),
            category = category,
            latitude = getDouble(getColumnIndexOrThrow("lat")),
            longitude = getDouble(getColumnIndexOrThrow("lon")),
            address = getString(getColumnIndexOrThrow("address")),
            description = getString(getColumnIndexOrThrow("description")),
            rating = if (isNull(ratingIdx)) null else getDouble(ratingIdx).toFloat(),
            reviewCount = getInt(getColumnIndexOrThrow("review_count")),
            totalReviews = getInt(getColumnIndexOrThrow("total_reviews")),
            reviewsUrl = if (isNull(reviewsUrlIdx)) null else getString(reviewsUrlIdx),
            workHours = getString(getColumnIndexOrThrow("work_hours")),
            phone = getString(getColumnIndexOrThrow("phone")),
            isOpenNow = if (isNull(openIdx)) null else getInt(openIdx) == 1,
            priceLevel = priceLevel,
            estimatedCost = getString(getColumnIndexOrThrow("estimated_cost")),
        ).withInferredPrice()
    }

    companion object {
        private const val DB_NAME = "uralsk_city_guide.db"
        private const val DB_VERSION = 2
    }
}
