package com.project.adm_all_service.service;

import com.project.adm_all_service.dtos.request.GestorDailyValueItemDto;
import com.project.adm_all_service.dtos.request.GestorSaveDailyValuesRequestDto;
import com.project.adm_all_service.dtos.response.ClosingResponseDto;
import com.project.adm_all_service.enums.StatusLaunch;
import com.project.adm_all_service.exception.BusinessException;
import com.project.adm_all_service.exception.ResourceNotFoundException;
import com.project.adm_all_service.model.*;
import com.project.adm_all_service.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ClosingService {

    private final NoteIndicatorRepository noteIndicatorRepository;
    private final CityRepository cityRepository;
    private final EnterpriseRepository enterpriseRepository;
    private final ClosingRepository closingRepository;
    private final LaunchAppointmentRepository launchAppointmentRepository;
    private final DoubleShiftService doubleShiftService;

    public ClosingService(NoteIndicatorRepository noteIndicatorRepository,
                          CityRepository cityRepository,
                          EnterpriseRepository enterpriseRepository,
                          ClosingRepository closingRepository,
                          LaunchAppointmentRepository launchAppointmentRepository,
                          DoubleShiftService doubleShiftService) {
        this.noteIndicatorRepository = noteIndicatorRepository;
        this.cityRepository = cityRepository;
        this.enterpriseRepository = enterpriseRepository;
        this.closingRepository = closingRepository;
        this.launchAppointmentRepository = launchAppointmentRepository;
        this.doubleShiftService = doubleShiftService;
    }

    /**
     * Salva os valores de diária por lançamento definidos pelo gestor.
     * Suporta múltiplos lançamentos no mesmo dia para o mesmo colaborador (dobra) via launchId.
     */
    @Transactional
    public void saveDailyValues(GestorSaveDailyValuesRequestDto request) {
        if (request.dailyValues() == null || request.dailyValues().isEmpty()) {
            return;
        }

        List<Long> launchIds = request.dailyValues().stream()
                .map(GestorDailyValueItemDto::launchId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<Long, LaunchAppointment> launchesById = launchIds.isEmpty()
                ? Collections.emptyMap()
                : launchAppointmentRepository.findAllWithEnterpriseByIdIn(launchIds).stream()
                        .collect(Collectors.toMap(LaunchAppointment::getId, Function.identity()));

        List<LaunchAppointment> toSave = new ArrayList<>();

        for (GestorDailyValueItemDto item : request.dailyValues()) {
            if (item.launchId() != null) {
                LaunchAppointment la = launchesById.get(item.launchId());
                if (la == null) {
                    continue;
                }
                if (!la.getNoteIndicator().getEnterprise().getId().equals(request.enterpriseId())) {
                    throw new BusinessException("O lançamento informado não pertence à empresa selecionada.");
                }
                la.setDailyValue(item.dailyValue());
                toSave.add(la);
            } else if (item.collaboratorId() != null && item.date() != null) {
                LocalDate date = LocalDate.parse(item.date());
                List<LaunchAppointment> matching = launchAppointmentRepository
                        .findByCollaborator_IdAndNoteIndicator_AppointmentDate(item.collaboratorId(), date)
                        .stream()
                        .filter(la -> la.getNoteIndicator() != null
                                && la.getNoteIndicator().getEnterprise() != null
                                && la.getNoteIndicator().getEnterprise().getId().equals(request.enterpriseId()))
                        .toList();
                for (LaunchAppointment la : matching) {
                    la.setDailyValue(item.dailyValue());
                    toSave.add(la);
                }
            }
        }

        if (!toSave.isEmpty()) {
            launchAppointmentRepository.saveAll(toSave);
        }
    }

    /**
     * Gera o relatório de fechamento da quinzena para uma empresa e cidade.
     * Horas extras = 10% do valor da diária.
     */
    @Transactional(readOnly = true)
    public ClosingResponseDto generateClosing(Long cityId, Long enterpriseId,
                                               Integer month, Integer year,
                                               Integer fortnight, BigDecimal dailyValue) {

        City city = cityRepository.findById(cityId)
                .orElseThrow(() -> new ResourceNotFoundException("Cidade não encontrada"));

        Enterprise enterprise = enterpriseRepository.findById(enterpriseId)
                .orElseThrow(() -> new ResourceNotFoundException("Empresa não encontrada"));

        // Define o intervalo de datas da quinzena
        LocalDate start;
        LocalDate end;
        if (fortnight == 1) {
            start = LocalDate.of(year, month, 1);
            end = LocalDate.of(year, month, 15);
        } else {
            start = LocalDate.of(year, month, 16);
            end = YearMonth.of(year, month).atEndOfMonth();
        }

        // Busca todos os NoteIndicators do período para a empresa com JOIN FETCH
        // (carrega LaunchAppointments e Collaborators em uma única query, eliminando N+1).
        List<NoteIndicator> noteIndicators = noteIndicatorRepository
                .findByEnterpriseWithLaunchesAndCollaborators(enterpriseId, start, end);

        // Dobras no período considerando todas as empresas (para sinalizar dobra entre empresas ou na mesma)
        Set<DoubleShiftKey> doubleShifts = doubleShiftService.findByPeriod(start, end);

        // Verifica se existe fechamento registrado
        Optional<Closing> existingClosing = closingRepository
                .findByEnterprise_IdAndMonthAndYearAndFortnight(enterpriseId, month, year, fortnight);

        boolean isClosed = existingClosing.isPresent() &&
                existingClosing.get().getClosingStatus() != null &&
                existingClosing.get().getClosingStatus().name().equals("FECHADO");

        String closedAt = existingClosing
                .map(c -> c.getClosedIn() != null ? c.getClosedIn().format(DateTimeFormatter.ofPattern("dd/MM/yyyy, HH:mm")) : null)
                .orElse(null);

        // Agrupa os lançamentos por colaborador
        Map<Long, List<LaunchAppointment>> launchByCollaborator = new LinkedHashMap<>();
        for (NoteIndicator ni : noteIndicators) {
            for (LaunchAppointment la : ni.getLaunchAppointments()) {
                Long collabId = la.getCollaborator().getId();
                launchByCollaborator.computeIfAbsent(collabId, k -> new ArrayList<>()).add(la);
            }
        }


        BigDecimal totalDiarias = BigDecimal.ZERO;
        BigDecimal totalOvertimeValue = BigDecimal.ZERO;

        List<ClosingResponseDto.CollaboratorClosingDto> collaboratorDtos = new ArrayList<>();

        for (Map.Entry<Long, List<LaunchAppointment>> entry : launchByCollaborator.entrySet()) {
            Collaborator collaborator = entry.getValue().get(0).getCollaborator();
            List<LaunchAppointment> launches = entry.getValue().stream()
                    .sorted(Comparator.comparing(
                            LaunchAppointment::getId,
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();

            // Registros com presença (cada turno de dobra conta uma diária)
            long presenceDays = launches.stream()
                    .filter(la -> la.getStatusLaunch() == StatusLaunch.PRESENCE)
                    .count();

            // Total de horas extras em decimal
            BigDecimal overtimeHoursTotal = launches.stream()
                    .filter(la -> la.getOvertime() != null)
                    .map(LaunchAppointment::getOvertime)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal collabDailyValue = dailyValue != null ? dailyValue : BigDecimal.ZERO;

            // Soma o valor de diária salvo por registro; se não salvo ainda, usa o valor global como fallback
            BigDecimal totalDailyValue = launches.stream()
                    .filter(la -> la.getStatusLaunch() == StatusLaunch.PRESENCE)
                    .map(la -> la.getDailyValue() != null ? la.getDailyValue() : collabDailyValue)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            // Descobre a base da diária para horas extras (primeira diária salva, ou fallback)
            BigDecimal baseDailyForOvertime = launches.stream()
                    .filter(la -> la.getStatusLaunch() == StatusLaunch.PRESENCE && la.getDailyValue() != null && la.getDailyValue().compareTo(BigDecimal.ZERO) > 0)
                    .map(LaunchAppointment::getDailyValue)
                    .findFirst()
                    .orElse(collabDailyValue);

            // Horas extras = 10% do valor da diária por hora extra
            BigDecimal overtimeRate = baseDailyForOvertime.multiply(new BigDecimal("0.10"));
            BigDecimal overtimeValue = overtimeRate.multiply(overtimeHoursTotal).setScale(2, RoundingMode.HALF_UP);

            BigDecimal total = totalDailyValue.add(overtimeValue);

            totalDiarias = totalDiarias.add(totalDailyValue);
            totalOvertimeValue = totalOvertimeValue.add(overtimeValue);

            // Monta os registros por dia — preserva TODOS os lançamentos na mesma data (sem sobrescrever)
            List<ClosingResponseDto.DayEntryDto> days = new ArrayList<>();
            for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
                final LocalDate date = d;
                List<LaunchAppointment> dayLaunches = launches.stream()
                        .filter(la -> {
                            NoteIndicator ni = la.getNoteIndicator();
                            return ni != null && date.equals(ni.getAppointmentDate());
                        })
                        .toList();

                boolean isDoubleShift = doubleShifts.contains(new DoubleShiftKey(collaborator.getId(), date));

                if (!dayLaunches.isEmpty()) {
                    for (LaunchAppointment la : dayLaunches) {
                        days.add(new ClosingResponseDto.DayEntryDto(
                                la.getId(),
                                date,
                                la.getStatusLaunch() != null ? la.getStatusLaunch().name() : null,
                                la.getOvertime(),
                                la.getObservation(),
                                la.getDailyValue(),
                                isDoubleShift && la.getStatusLaunch() == StatusLaunch.PRESENCE
                        ));
                    }
                } else {
                    days.add(new ClosingResponseDto.DayEntryDto(null, date, null, null, null, null, false));
                }
            }

            collaboratorDtos.add(new ClosingResponseDto.CollaboratorClosingDto(
                    collaborator.getId(),
                    collaborator.getName(),
                    collaborator.getCpf(),
                    collaborator.getPix(),
                    days,
                    (int) presenceDays,
                    collabDailyValue,
                    totalDailyValue,
                    overtimeHoursTotal,
                    overtimeValue,
                    total
            ));
        }

        BigDecimal grandTotal = totalDiarias.add(totalOvertimeValue);

        return new ClosingResponseDto(
                cityId,
                city.getName(),
                enterpriseId,
                enterprise.getName(),
                month,
                year,
                fortnight,
                start,
                end,
                dailyValue,
                isClosed,
                closedAt,
                collaboratorDtos,
                totalDiarias,
                totalOvertimeValue,
                grandTotal
        );
    }

    /**
     * Resumo da quinzena atual para um colaborador específico (para exibição na listagem de RH).
     */
    public Map<String, Object> getCollaboratorFortnightSummary(Long collaboratorId) {
        LocalDate today = LocalDate.now();
        LocalDate start;
        LocalDate end;
        int fortnight;

        if (today.getDayOfMonth() <= 15) {
            start = LocalDate.of(today.getYear(), today.getMonth(), 1);
            end = LocalDate.of(today.getYear(), today.getMonth(), 15);
            fortnight = 1;
        } else {
            start = LocalDate.of(today.getYear(), today.getMonth(), 16);
            end = YearMonth.from(today).atEndOfMonth();
            fortnight = 2;
        }

        List<LaunchAppointment> periodLaunches = launchAppointmentRepository
                .findByCollaboratorAndPeriod(collaboratorId, start, end);

        long presenceDays = 0;
        BigDecimal overtimeTotal = BigDecimal.ZERO;

        for (LaunchAppointment la : periodLaunches) {
            if (la.getStatusLaunch() == StatusLaunch.PRESENCE) {
                presenceDays++;
            }
            if (la.getOvertime() != null) {
                overtimeTotal = overtimeTotal.add(la.getOvertime());
            }
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("collaboratorId", collaboratorId);
        summary.put("fortnight", fortnight);
        summary.put("periodStart", start.toString());
        summary.put("periodEnd", end.toString());
        summary.put("totalDays", presenceDays);
        summary.put("overtimeHours", overtimeTotal);

        return summary;
    }

    /**
     * Resumo da quinzena atual para TODOS os colaboradores — 1 única query.
     * Usado pela listagem de RH para evitar N+1.
     */
    public List<Map<String, Object>> getAllCollaboratorFortnightSummaries() {
        LocalDate today = LocalDate.now();
        LocalDate start;
        LocalDate end;
        int fortnight;

        if (today.getDayOfMonth() <= 15) {
            start = LocalDate.of(today.getYear(), today.getMonth(), 1);
            end = LocalDate.of(today.getYear(), today.getMonth(), 15);
            fortnight = 1;
        } else {
            start = LocalDate.of(today.getYear(), today.getMonth(), 16);
            end = YearMonth.from(today).atEndOfMonth();
            fortnight = 2;
        }

        List<LaunchAppointment> periodLaunches = launchAppointmentRepository
                .findAllWithCollaboratorByPeriod(start, end);

        // Agrupa por collaboratorId em memória (já é 1 única query)
        Map<Long, long[]> presenceByCollaborator = new LinkedHashMap<>();
        Map<Long, BigDecimal> overtimeByCollaborator = new LinkedHashMap<>();

        for (LaunchAppointment la : periodLaunches) {
            if (la.getCollaborator() == null) continue;
            Long collabId = la.getCollaborator().getId();

            if (la.getStatusLaunch() == StatusLaunch.PRESENCE) {
                presenceByCollaborator.merge(collabId, new long[]{1}, (a, b) -> new long[]{a[0] + 1});
            }
            if (la.getOvertime() != null) {
                overtimeByCollaborator.merge(collabId, la.getOvertime(), BigDecimal::add);
            }
        }

        // Une os dois mapas em uma lista de summaries
        Set<Long> allCollabIds = new LinkedHashSet<>();
        allCollabIds.addAll(presenceByCollaborator.keySet());
        allCollabIds.addAll(overtimeByCollaborator.keySet());

        final int currentFortnight = fortnight;
        final LocalDate periodStart = start;
        final LocalDate periodEnd = end;

        return allCollabIds.stream().map(collabId -> {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("collaboratorId", collabId);
            summary.put("fortnight", currentFortnight);
            summary.put("periodStart", periodStart.toString());
            summary.put("periodEnd", periodEnd.toString());
            long[] days = presenceByCollaborator.getOrDefault(collabId, new long[]{0});
            summary.put("totalDays", days[0]);
            summary.put("overtimeHours", overtimeByCollaborator.getOrDefault(collabId, BigDecimal.ZERO));
            return summary;
        }).collect(Collectors.toList());
    }
}
