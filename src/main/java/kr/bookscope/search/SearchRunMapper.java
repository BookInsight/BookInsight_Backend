package kr.bookscope.search;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import kr.bookscope.search.SearchData.GeneratedKey;
import kr.bookscope.search.SearchData.ResultRow;
import kr.bookscope.search.SearchData.RunRow;
import kr.bookscope.search.SearchData.RunSummaryRow;

@Mapper
interface SearchRunMapper {
    String OWNED_PROPOSAL_RUNS = """
            FROM search_runs r JOIN proposals p ON p.proposal_id = r.proposal_id
            WHERE p.member_id = #{memberId} AND p.proposal_id = #{proposalId}
            """;

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM proposals WHERE member_id = #{memberId} AND proposal_id = #{proposalId}
            )
            """)
    boolean ownsProposal(@Param("memberId") long memberId, @Param("proposalId") long proposalId);

    @Select("SELECT r.search_run_id, r.status, r.executed_at " + OWNED_PROPOSAL_RUNS + """
            ORDER BY r.executed_at DESC, r.search_run_id DESC
            LIMIT #{size} OFFSET #{offset}
            """)
    List<RunSummaryRow> history(@Param("memberId") long memberId, @Param("proposalId") long proposalId,
            @Param("size") int size, @Param("offset") long offset);

    @Select("SELECT COUNT(*) " + OWNED_PROPOSAL_RUNS)
    long countHistory(@Param("memberId") long memberId, @Param("proposalId") long proposalId);

    @Insert("""
            INSERT INTO search_runs (proposal_id, input_snapshot_json, query_text, embedding_model, vector_dimension,
                retrieval_config_json, status, error_code, executed_at, completed_at)
            SELECT proposal_id, #{snapshot}, #{query}, #{model}, #{dimensions}, #{config}, #{status}, #{errorCode},
                #{started}, #{finished}
            FROM proposals WHERE member_id = #{memberId} AND proposal_id = #{proposalId}
            """)
    @Options(useGeneratedKeys = true, keyProperty = "key.id", keyColumn = "search_run_id")
    int insertRun(@Param("memberId") long memberId, @Param("proposalId") long proposalId,
            @Param("snapshot") String snapshot, @Param("query") String query, @Param("model") String model,
            @Param("dimensions") int dimensions, @Param("config") String config, @Param("status") String status,
            @Param("errorCode") String errorCode, @Param("started") LocalDateTime started,
            @Param("finished") LocalDateTime finished, @Param("key") GeneratedKey key);

    @Insert("""
            INSERT INTO search_results (search_run_id, document_id, result_rank, distance_value, metric, evidence_snapshot_json)
            VALUES (#{runId}, #{documentId}, #{rank}, #{distance}, #{metric}, #{evidence})
            """)
    void insertResult(@Param("runId") long runId, @Param("documentId") long documentId, @Param("rank") int rank,
            @Param("distance") double distance, @Param("metric") String metric, @Param("evidence") String evidence);

    @Select("""
            SELECT r.search_run_id, r.proposal_id, r.input_snapshot_json, r.status, r.error_code, r.executed_at
            FROM search_runs r JOIN proposals p ON p.proposal_id = r.proposal_id
            WHERE p.member_id = #{memberId} AND r.search_run_id = #{runId}
            """)
    RunRow findRun(@Param("memberId") long memberId, @Param("runId") long runId);

    @Select("""
            SELECT search_result_id, document_id, result_rank, distance_value, metric, evidence_snapshot_json
            FROM search_results WHERE search_run_id = #{runId} ORDER BY result_rank
            """)
    List<ResultRow> results(long runId);

    @Select("""
            SELECT s.search_result_id, s.document_id, s.result_rank, s.distance_value, s.metric, s.evidence_snapshot_json
            FROM search_results s JOIN search_runs r ON r.search_run_id = s.search_run_id
            JOIN proposals p ON p.proposal_id = r.proposal_id
            WHERE p.member_id = #{memberId} AND r.search_run_id = #{runId} AND s.search_result_id = #{resultId}
            """)
    ResultRow findEvidence(@Param("memberId") long memberId, @Param("runId") long runId, @Param("resultId") long resultId);
}
