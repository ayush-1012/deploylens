package com.deploylens.search;

import com.deploylens.account.CurrentUser;
import com.deploylens.core.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SearchController {

    private final SearchService search;

    SearchController(SearchService search) {
        this.search = search;
    }

    @GetMapping("/api/search")
    List<SearchService.Hit> search(@AuthenticationPrincipal CurrentUser user, @RequestParam String q) {
        if (q.isBlank() || q.length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search for between 1 and 500 characters");
        }
        return search.search(user.orgId(), q, 20);
    }
}
