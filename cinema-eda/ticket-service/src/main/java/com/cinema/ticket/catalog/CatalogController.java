package com.cinema.ticket.catalog;

import com.cinema.common.cache.JsonCache;
import com.cinema.common.db.DbRouting;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Каталог. Ответы GET содержат заголовки:
 *  X-Read-From: redis | replica | primary - откуда реально прочитаны данные;
 *  X-Cache: HIT | MISS | BYPASS.
 */
@RestController
public class CatalogController {

    public record NewMovie(String title, String genre, Integer durationMin, Integer releaseYear) {
    }

    public record NewShow(Long movieId, Long hallId, Instant startsAt, BigDecimal basePrice) {
    }

    private final CatalogService catalog;

    public CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/movies")
    public ResponseEntity<List<CatalogService.MovieDto>> movies() {
        List<CatalogService.MovieDto> body = catalog.movies();
        String cache = JsonCache.lastResult();
        String from = "HIT".equals(cache) ? "redis" : DbRouting.lastTarget();
        return ResponseEntity.ok().header("X-Cache", cache).header("X-Read-From", from).body(body);
    }

    @PostMapping("/movies")
    public ResponseEntity<Movie> createMovie(@RequestBody NewMovie r) {
        if (r.title() == null || r.title().isBlank() || r.genre() == null || r.durationMin() == null
                || r.releaseYear() == null) {
            throw new IllegalArgumentException("Нужны title, genre, durationMin, releaseYear");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(catalog.createMovie(r.title(), r.genre(), r.durationMin(), r.releaseYear()));
    }

    @GetMapping("/shows")
    public ResponseEntity<List<CatalogService.ShowDto>> shows(@RequestParam(required = false) Long movieId,
                                                              @RequestParam(required = false) LocalDate date) {
        List<CatalogService.ShowDto> body = catalog.shows(movieId, date != null ? date : LocalDate.now());
        return ResponseEntity.ok().header("X-Read-From", DbRouting.lastTarget()).body(body);
    }

    @PostMapping("/shows")
    public ResponseEntity<Show> createShow(@RequestBody NewShow r) {
        if (r.movieId() == null || r.hallId() == null || r.startsAt() == null || r.basePrice() == null) {
            throw new IllegalArgumentException("Нужны movieId, hallId, startsAt, basePrice");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(catalog.createShow(r.movieId(), r.hallId(), r.startsAt(), r.basePrice()));
    }

    @GetMapping("/cinemas")
    public List<CatalogService.CinemaDto> cinemas() {
        return catalog.cinemas();
    }
}
