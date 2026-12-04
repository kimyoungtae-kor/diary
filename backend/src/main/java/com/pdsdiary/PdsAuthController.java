package com.pdsdiary;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
class PdsAuthController {
    private final PdsAccounts accounts;
    private final SecurityContextLogoutHandler sessionLogout = new SecurityContextLogoutHandler();

    PdsAuthController(PdsAccounts accounts) {
        this.accounts = accounts;
    }

    record Registration(String loginId, String password) {}
    record PasswordChange(String currentPassword, String newPassword) {}

    @GetMapping("/csrf")
    Map<String, String> csrf(CsrfToken csrf) {
        return Map.of("headerName", csrf.getHeaderName(), "token", csrf.getToken());
    }

    @GetMapping("/me")
    Map<String, String> currentAccount(@AuthenticationPrincipal PdsPrincipal principal) {
        return Map.of("loginId", principal.loginId());
    }

    @PostMapping("/register")
    ResponseEntity<Map<String, String>> register(@RequestBody Registration input) {
        String loginId = PdsAccounts.normalizeLoginId(input.loginId());
        if (!PdsAccounts.validLoginId(loginId)) {
            return ResponseEntity.badRequest().body(Map.of("message",
                "아이디는 영문이나 숫자로 시작하고, 영문·숫자·점·밑줄·하이픈을 사용해 3~64자로 입력해 주세요."));
        }
        if (!PdsAccounts.validPassword(input.password())) {
            return ResponseEntity.badRequest().body(Map.of("message", "비밀번호를 12~128자로 입력해 주세요."));
        }
        try {
            accounts.register(loginId, input.password());
        } catch (DuplicateKeyException duplicate) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "이미 사용 중인 아이디입니다."));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("loginId", loginId));
    }

    @PostMapping("/password")
    ResponseEntity<Map<String, String>> changePassword(@RequestBody PasswordChange input,
        @AuthenticationPrincipal PdsPrincipal principal, Authentication authentication,
        HttpServletRequest request, HttpServletResponse response) {
        if (!PdsAccounts.validPassword(input.currentPassword())) {
            return ResponseEntity.badRequest().body(Map.of("message", "현재 비밀번호를 확인해 주세요."));
        }
        if (!PdsAccounts.validPassword(input.newPassword())) {
            return ResponseEntity.badRequest().body(Map.of("message", "새 비밀번호를 12~128자로 입력해 주세요."));
        }
        if (input.currentPassword().equals(input.newPassword())) {
            return ResponseEntity.badRequest().body(Map.of("message", "현재와 다른 비밀번호를 입력해 주세요."));
        }

        PdsAccounts.PasswordChangeResult result = accounts.changePassword(principal, input.currentPassword(), input.newPassword());
        if (result == PdsAccounts.PasswordChangeResult.WRONG_PASSWORD) {
            return ResponseEntity.badRequest().body(Map.of("message", "현재 비밀번호를 확인해 주세요."));
        }
        sessionLogout.logout(request, response, authentication);
        if (result == PdsAccounts.PasswordChangeResult.STALE_SESSION) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "다시 로그인해 주세요."));
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> invalidRequest() {
        return ResponseEntity.badRequest().body(Map.of("message", "입력값의 형식을 확인해 주세요."));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, String>> storageUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .body(Map.of("message", "저장소와 통신할 수 없습니다. 잠시 후 다시 시도해 주세요."));
    }
}
