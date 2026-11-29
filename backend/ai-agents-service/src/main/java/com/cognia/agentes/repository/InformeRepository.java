package com.cognia.agentes.repository;

import com.cognia.agentes.entity.InformeAgente;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InformeRepository extends JpaRepository<InformeAgente, Long> {
    Optional<InformeAgente> findFirstByResultadoOrderByIdDesc(String resultado);

    List<InformeAgente> findAllByOrderByIdDesc(Pageable pageable);
}
