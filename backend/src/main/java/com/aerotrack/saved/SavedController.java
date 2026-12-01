package com.aerotrack.saved;

import com.aerotrack.account.CurrentAccount;
import com.aerotrack.api.FeatureDisabledException;
import com.aerotrack.api.NotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * The signed-in user's saved map filters and watchlist. Everything here needs a signed-in account (401
 * otherwise); changes need the CSRF header like every other state-changing request.
 */
@RestController
@RequestMapping("/api/v1/me")
public class SavedController {

    private final ObjectProvider<SavedRepository> saved;

    public SavedController(ObjectProvider<SavedRepository> saved) {
        this.saved = saved;
    }

    @GetMapping("/filters")
    public List<SavedFilter> filters(HttpServletRequest request) {
        return repo().filters(user(request));
    }

    @PostMapping("/filters")
    public SavedFilter saveFilter(@RequestBody(required = false) SavedFilter body, HttpServletRequest request) {
        long user = user(request);
        return repo().saveFilter(user, SavedFilter.validated(body));
    }

    @DeleteMapping("/filters/{id}")
    public ResponseEntity<Void> deleteFilter(@PathVariable long id, HttpServletRequest request) {
        if (!repo().deleteFilter(user(request), id)) {
            throw new NotFoundException("No saved filter " + id);
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/watchlist")
    public List<WatchItem> watchlist(HttpServletRequest request) {
        return repo().watchlist(user(request));
    }

    @PostMapping("/watchlist")
    public WatchItem addWatch(@RequestBody(required = false) WatchItem body, HttpServletRequest request) {
        long user = user(request);
        return repo().addWatch(user, WatchItem.validated(body));
    }

    @DeleteMapping("/watchlist/{id}")
    public ResponseEntity<Void> deleteWatch(@PathVariable long id, HttpServletRequest request) {
        if (!repo().deleteWatch(user(request), id)) {
            throw new NotFoundException("No watchlist item " + id);
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(LimitReachedException.class)
    public ProblemDetail limit(LimitReachedException e) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        pd.setTitle("Limit reached");
        return pd;
    }

    private static long user(HttpServletRequest request) {
        Long id = CurrentAccount.id(request);
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to use saved filters and watchlists");
        }
        return id;
    }

    private SavedRepository repo() {
        SavedRepository repo = saved.getIfAvailable();
        if (repo == null) {
            throw new FeatureDisabledException("Saved filters and watchlists need a database (db profile).");
        }
        return repo;
    }
}
