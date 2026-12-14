package kr.bookscope.proposal;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ProposalMapper {
    String COLUMNS = """
            proposal_id, topic_summary, working_title, genre, target_readers, intent, outline,
            sample_text, created_at, updated_at
            """;

    @Select("SELECT " + COLUMNS + """
            FROM proposals
            WHERE member_id = #{memberId}
            ORDER BY updated_at DESC, proposal_id DESC
            LIMIT #{size} OFFSET #{offset}
            """)
    List<Proposal> findPage(@Param("memberId") long memberId, @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM proposals WHERE member_id = #{memberId}")
    long countByMember(long memberId);

    @Select("SELECT " + COLUMNS + "FROM proposals WHERE member_id = #{memberId} AND proposal_id = #{proposalId}")
    Proposal find(@Param("memberId") long memberId, @Param("proposalId") long proposalId);

    @Insert("""
            INSERT INTO proposals (
                member_id, topic_summary, working_title, genre, target_readers, intent,
                outline, sample_text, created_at, updated_at
            ) VALUES (
                #{memberId}, #{fields.topicSummary}, #{fields.workingTitle,jdbcType=VARCHAR},
                #{fields.genre,jdbcType=VARCHAR}, #{fields.targetReaders,jdbcType=VARCHAR},
                #{fields.intent,jdbcType=VARCHAR}, #{fields.outline,jdbcType=VARCHAR},
                #{fields.sampleText,jdbcType=VARCHAR}, #{now}, #{now}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "key.id", keyColumn = "proposal_id")
    void insert(@Param("memberId") long memberId, @Param("fields") Map<String, String> fields,
            @Param("now") LocalDateTime now, @Param("key") GeneratedKey key);

    @Update("""
            <script>
            UPDATE proposals
            <set>
                <if test="fields.containsKey('topicSummary')">topic_summary = #{fields.topicSummary},</if>
                <if test="fields.containsKey('workingTitle')">working_title = #{fields.workingTitle,jdbcType=VARCHAR},</if>
                <if test="fields.containsKey('genre')">genre = #{fields.genre,jdbcType=VARCHAR},</if>
                <if test="fields.containsKey('targetReaders')">target_readers = #{fields.targetReaders,jdbcType=VARCHAR},</if>
                <if test="fields.containsKey('intent')">intent = #{fields.intent,jdbcType=VARCHAR},</if>
                <if test="fields.containsKey('outline')">outline = #{fields.outline,jdbcType=VARCHAR},</if>
                <if test="fields.containsKey('sampleText')">sample_text = #{fields.sampleText,jdbcType=VARCHAR},</if>
                updated_at = #{now}
            </set>
            WHERE member_id = #{memberId} AND proposal_id = #{proposalId}
            </script>
            """)
    int update(@Param("memberId") long memberId, @Param("proposalId") long proposalId,
            @Param("fields") Map<String, String> fields, @Param("now") LocalDateTime now);

    @Delete("DELETE FROM proposals WHERE member_id = #{memberId} AND proposal_id = #{proposalId}")
    int delete(@Param("memberId") long memberId, @Param("proposalId") long proposalId);

    class GeneratedKey {
        private long id;

        public long getId() {
            return id;
        }

        public void setId(long id) {
            this.id = id;
        }
    }
}
