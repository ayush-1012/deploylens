package com.deploylens.documents;

import com.deploylens.account.CurrentUser;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class DocumentController {

    private final DocumentService documents;

    DocumentController(DocumentService documents) {
        this.documents = documents;
    }

    @GetMapping("/api/documents")
    List<DocumentService.Document> list(@AuthenticationPrincipal CurrentUser user) {
        return documents.list(user.orgId());
    }

    @PostMapping("/api/documents")
    @ResponseStatus(HttpStatus.CREATED)
    DocumentService.Document upload(@AuthenticationPrincipal CurrentUser user,
                                    @RequestParam MultipartFile file) throws IOException {
        return documents.upload(user.orgId(), file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping(value = "/api/documents/{id}/content", produces = MediaType.APPLICATION_JSON_VALUE)
    Map<String, String> content(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        return Map.of("content", documents.content(user.orgId(), id));
    }

    @DeleteMapping("/api/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        documents.delete(user.orgId(), id);
    }
}
