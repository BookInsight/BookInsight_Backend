package kr.bookscope.search;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import kr.bookscope.search.ComparisonData.ComparisonLink;
import kr.bookscope.search.ComparisonData.ComparisonRow;
import kr.bookscope.search.SearchData.GeneratedKey;

@Mapper
interface ComparisonMapper {
    @Insert("""
            INSERT INTO comparison_runs (search_run_id, input_snapshot_json, llm_model, prompt_version,
                generation_config_json, report_schema_version, report_json, status, error_code, executed_at, completed_at)
            SELECT r.search_run_id, #{input}, #{model}, #{promptVersion}, #{config}, #{schemaVersion},
                #{report,jdbcType=VARCHAR}, #{status}, #{errorCode,jdbcType=VARCHAR}, #{started}, #{finished}
            FROM search_runs r JOIN proposals p ON p.proposal_id = r.proposal_id
            WHERE p.member_id = #{memberId} AND r.search_run_id = #{runId}
            """)
    @Options(useGeneratedKeys = true, keyProperty = "key.id", keyColumn = "comparison_run_id")
    int insertRun(@Param("memberId") long memberId, @Param("runId") long runId, @Param("input") String input,
            @Param("model") String model, @Param("promptVersion") String promptVersion, @Param("config") String config,
            @Param("schemaVersion") String schemaVersion, @Param("report") String report, @Param("status") String status,
            @Param("errorCode") String errorCode, @Param("started") LocalDateTime started,
            @Param("finished") LocalDateTime finished, @Param("key") GeneratedKey key);

    @Insert("""
            INSERT INTO comparison_sources (comparison_run_id, search_result_id, selection_order, context_snapshot_json)
            VALUES (#{comparisonId}, #{resultId}, #{order}, #{context})
            """)
    void insertSource(@Param("comparisonId") long comparisonId, @Param("resultId") long resultId,
            @Param("order") int order, @Param("context") String context);

    @Select("""
            SELECT c.comparison_run_id, c.search_run_id, c.input_snapshot_json, c.status, c.llm_model,
                   c.executed_at, c.report_json, c.error_code
            FROM comparison_runs c JOIN search_runs r ON r.search_run_id = c.search_run_id
            JOIN proposals p ON p.proposal_id = r.proposal_id
            WHERE p.member_id = #{memberId} AND c.comparison_run_id = #{comparisonId}
            """)
    ComparisonRow find(@Param("memberId") long memberId, @Param("comparisonId") long comparisonId);

    @Select("""
            SELECT search_result_id FROM comparison_sources
            WHERE comparison_run_id = #{comparisonId} ORDER BY selection_order
            """)
    List<Long> selectedResultIds(long comparisonId);

    @Select("""
            <script>
            SELECT search_run_id, comparison_run_id
            FROM comparison_runs
            WHERE search_run_id IN
            <foreach item="id" collection="runIds" open="(" separator="," close=")">
                #{id}
            </foreach>
            ORDER BY executed_at DESC, comparison_run_id DESC
            </script>
            """)
    List<ComparisonLink> links(@Param("runIds") List<Long> runIds);
}
