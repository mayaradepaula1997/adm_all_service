package com.project.adm_all_service.service;

import com.project.adm_all_service.enums.StatusLaunch;
import com.project.adm_all_service.repository.LaunchAppointmentRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Identifica dobras: colaborador com mais de um lançamento de presença na mesma data,
 * seja na mesma empresa ou em empresas diferentes.
 */
@Service
public class DoubleShiftService {

    private final LaunchAppointmentRepository launchAppointmentRepository;

    public DoubleShiftService(LaunchAppointmentRepository launchAppointmentRepository) {
        this.launchAppointmentRepository = launchAppointmentRepository;
    }

    public Set<DoubleShiftKey> findByPeriod(LocalDate start, LocalDate end) {
        return launchAppointmentRepository
                .findDoubleShiftsByPeriod(start, end, StatusLaunch.PRESENCE)
                .stream()
                .map(p -> new DoubleShiftKey(p.getCollaboratorId(), p.getAppointmentDate()))
                .collect(Collectors.toUnmodifiableSet());
    }
}
