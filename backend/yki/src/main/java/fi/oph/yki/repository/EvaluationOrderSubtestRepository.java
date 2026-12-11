package fi.oph.yki.repository;

import fi.oph.yki.model.EvaluationOrderSubtest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface EvaluationOrderSubtestRepository extends JpaRepository<EvaluationOrderSubtest, Long> {}
