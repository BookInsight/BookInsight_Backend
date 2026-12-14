package kr.bookscope.auth;

import java.util.Locale;
import kr.bookscope.auth.MemberMapper.PublicMember;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MemberService implements UserDetailsService {
    private final MemberMapper members;
    private final PasswordEncoder passwords;

    public MemberService(MemberMapper members, PasswordEncoder passwords) {
        this.members = members;
        this.passwords = passwords;
    }

    @Transactional
    public PublicMember signup(String email, String password, String displayName) {
        String normalized = normalizeEmail(email);
        String name = displayName == null || displayName.isBlank() ? null : displayName.strip();
        members.insert(normalized, passwords.encode(password), name);
        return publicMember(normalized);
    }

    public PublicMember publicMember(String email) {
        return requireMember(email).toPublicMember();
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        var member = requireMember(email);
        return User.withUsername(member.email()).password(member.passwordHash()).roles("MEMBER").build();
    }

    private MemberMapper.Member requireMember(String email) {
        var member = members.findByEmail(normalizeEmail(email));
        if (member == null) {
            throw new UsernameNotFoundException("등록된 회원을 찾을 수 없습니다.");
        }
        return member;
    }

    private static String normalizeEmail(String email) {
        return email.toLowerCase(Locale.ROOT);
    }
}
