package kr.bookscope.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import kr.bookscope.auth.MemberMapper.PublicMember;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final MemberService members;
    private final AuthenticationManager authentication;
    private final SecurityContextRepository contexts;
    private final SessionAuthenticationStrategy sessions;
    private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

    public AuthController(MemberService members, AuthenticationManager authentication,
            SecurityContextRepository contexts, SessionAuthenticationStrategy sessions) {
        this.members = members;
        this.authentication = authentication;
        this.contexts = contexts;
        this.sessions = sessions;
        logout.setSecurityContextRepository(contexts);
    }

    @GetMapping("/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    PublicMember signup(@Valid @RequestBody SignupInput input) {
        return members.signup(input.email(), input.password(), input.displayName());
    }

    @PostMapping("/login")
    PublicMember login(@Valid @RequestBody LoginInput input, HttpServletRequest request, HttpServletResponse response) {
        Authentication authenticated = authentication.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(input.email(), input.password()));
        PublicMember member = members.publicMember(authenticated.getName());
        sessions.onAuthentication(authenticated, request, response);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authenticated);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return member;
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(Authentication member, HttpServletRequest request, HttpServletResponse response) {
        logout.logout(request, response, member);
    }

    @GetMapping("/me")
    PublicMember me(Authentication member) {
        return members.publicMember(member.getName());
    }

    record CsrfResponse(String headerName, String token) {}

    record SignupInput(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 15, max = 128) String password,
            @Size(max = 50) String displayName) {}

    record LoginInput(
            @NotBlank @Email @Size(max = 254) String email,
            @NotEmpty @Size(max = 128) String password) {}
}
