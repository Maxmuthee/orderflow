package io.github.maxmuthee.orderflow.auth.web;

import java.util.UUID;

import io.github.maxmuthee.orderflow.auth.user.UserRepository;
import io.github.maxmuthee.orderflow.auth.web.Dtos.RoleChange;
import io.github.maxmuthee.orderflow.auth.web.Dtos.UserView;
import io.github.maxmuthee.orderflow.common.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "users")
@SecurityRequirement(name = "bearer")
class UserController {

    private final UserRepository users;

    UserController(UserRepository users) {
        this.users = users;
    }

    @GetMapping("/api/users/me")
    @Operation(summary = "The signed-in user's profile")
    UserView me(Authentication auth) {
        return users.findById(UUID.fromString(auth.getName())).map(UserView::of)
                .orElseThrow(() -> ApiException.notFound("User"));
    }

    @GetMapping("/api/admin/users")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List users, newest first (admin)")
    Page<UserView> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return users.findAll(pageable).map(UserView::of);
    }

    @PatchMapping("/api/admin/users/{id}/role")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    @Operation(summary = "Change a user's role (admin). Takes effect on their next token.")
    UserView changeRole(@PathVariable UUID id, @Valid @RequestBody RoleChange change) {
        var user = users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
        user.setRole(change.role());
        return UserView.of(user);
    }
}
