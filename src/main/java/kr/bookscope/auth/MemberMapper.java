package kr.bookscope.auth;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MemberMapper {
    @Select("""
        SELECT member_id AS memberId, email, password_hash AS passwordHash, display_name AS displayName
        FROM members
        WHERE email = #{email}
        """)
    Member findByEmail(String email);

    @Insert("""
        INSERT INTO members (email, password_hash, display_name)
        VALUES (#{email}, #{passwordHash}, #{displayName})
        """)
    void insert(@Param("email") String email, @Param("passwordHash") String passwordHash,
                @Param("displayName") String displayName);

    record Member(long memberId, String email, String passwordHash, String displayName) {
        PublicMember toPublicMember() {
            return new PublicMember(memberId, email, displayName);
        }
    }

    record PublicMember(long memberId, String email, String displayName) {}
}
