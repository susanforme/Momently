CREATE TABLE movie (
    sequence INTEGER PRIMARY KEY,
    id TEXT NOT NULL UNIQUE,
    title TEXT NOT NULL CHECK(length(trim(title)) > 0),
    release_year INTEGER CHECK(release_year BETWEEN 1 AND 9999)
);

CREATE TABLE personal_movie (
    movie_id TEXT NOT NULL PRIMARY KEY REFERENCES movie(id) ON DELETE CASCADE,
    rating INTEGER CHECK(rating BETWEEN 0 AND 20)
);

CREATE TABLE viewing (
    sequence INTEGER PRIMARY KEY,
    id TEXT NOT NULL UNIQUE,
    movie_id TEXT NOT NULL REFERENCES movie(id) ON DELETE CASCADE,
    watched_on TEXT,
    note TEXT NOT NULL
);

CREATE INDEX viewing_history ON viewing(movie_id, watched_on DESC, sequence DESC);

PRAGMA user_version = 1;
