package com.pdsdiary;

import java.util.List;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

final class PdsPrincipal implements UserDetails, CredentialsContainer {
    private static final List<GrantedAuthority> AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_USER"));

    private final long userId;
    private final String loginId;
    private final int authVersion;
    private String passwordHash;

    PdsPrincipal(long userId, String loginId, int authVersion, String passwordHash) {
        this.userId = userId;
        this.loginId = loginId;
        this.authVersion = authVersion;
        this.passwordHash = passwordHash;
    }

    long userId() { return userId; }
    String loginId() { return loginId; }
    int authVersion() { return authVersion; }

    @Override
    public String getUsername() { return loginId; }

    @Override
    public String getPassword() { return passwordHash; }

    @Override
    public List<GrantedAuthority> getAuthorities() { return AUTHORITIES; }

    @Override
    public void eraseCredentials() { passwordHash = null; }
}
