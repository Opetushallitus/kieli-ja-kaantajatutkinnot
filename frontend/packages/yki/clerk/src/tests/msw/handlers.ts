import dayjs from 'dayjs';
import { http, HttpResponse } from 'msw';

import { APIEndpoints } from 'enums/api';
import { ClerkExamSessionSummary } from 'interfaces/clerkExamSession';
import { ClerkOrganizerResponse } from 'interfaces/clerkOrganizer';
import {
  ExamDateLanguage,
  ExamDateResponse,
  LanguageEvaluation,
  UpdateEvaluationRequest,
  UpdateExamDateRequest,
} from 'interfaces/examDate';
import { activeQuarantines } from 'tests/msw/fixtures/activeQuarantines';
import {
  clerkExamSession,
  clerkExamSessions,
} from 'tests/msw/fixtures/clerkExamSession';
import { customerDetails } from 'tests/msw/fixtures/customerDetails';
import { allCustomers } from 'tests/msw/fixtures/customersSearch';
import { examDates } from 'tests/msw/fixtures/examDate';
import { examSessions } from 'tests/msw/fixtures/examSession';
import { findByOidResponse } from 'tests/msw/fixtures/findByOid';
import { findByOidsResponse } from 'tests/msw/fixtures/findByOids';
import { findOrganizations } from 'tests/msw/fixtures/findOrganizations';
import { maatJaValtiot2Response } from 'tests/msw/fixtures/maatjavaltiot2';
import { organizers } from 'tests/msw/fixtures/organizers';
import { quarantineMatches } from 'tests/msw/fixtures/quarantineMatches';
import { quarantineReviews } from 'tests/msw/fixtures/quarantineReviews';

const initialOrganizers = JSON.stringify(organizers.organizers);
const initialExamDates = JSON.stringify(examDates);

// Used by Cypress support, which is excluded from the main tsconfig.
// ts-unused-exports:disable-next-line
export const resetData = () => {
  organizers.organizers = JSON.parse(initialOrganizers);
  examDates.splice(0, examDates.length, ...JSON.parse(initialExamDates));
};

interface QuarantineReviewRequest {
  quarantined: boolean;
}

const notFound = () => new HttpResponse(null, { status: 404 });

const adminUser = {
  identity: {
    username: 'ykitestaaja',
    oid: '1.2.246.562.24.98107285507',
    organizations: [
      {
        oid: '1.2.246.562.10.00000000001',
        permissions: [{ palvelu: 'YKI', oikeus: 'YLLAPITAJA' }],
      },
    ],
    lang: 'fi',
  },
};

const v2User = {
  oid: '1.2.246.562.10.28646781493',
  isAdmin: true,
  isOrganizer: true,
  isCustomerService: false,
};

export const handlers = [
  http.get(APIEndpoints.User, () => {
    return HttpResponse.json(adminUser);
    //return HttpResponse.json(NoSessionResponse);
  }),
  http.get(APIEndpoints.AuthUser, () => {
    return HttpResponse.json(v2User);
  }),
  http.get(APIEndpoints.CountryCodes, () =>
    HttpResponse.json(maatJaValtiot2Response),
  ),
  http.get(APIEndpoints.ClerkOrganizer, () => HttpResponse.json(organizers)),
  http.get(`${APIEndpoints.Organizer}/:oid`, ({ params }) => {
    const oid = params?.oid as string | undefined;
    const organizer = organizers.organizers.find((o) => {
      return o.oid === oid;
    });
    if (organizer) {
      return HttpResponse.json({ organizers: [organizer] });
    } else {
      return notFound();
    }
  }),
  http.put(
    `${APIEndpoints.ClerkOrganizer}/:oid`,
    async ({ params, request }) => {
      const organizerOid = params.oid as string;
      const updatedData = (await request.json()) as Record<string, unknown>;
      const organizerIndex = organizers.organizers.findIndex(
        (o) => o.oid === organizerOid,
      );
      if (organizerIndex !== -1) {
        organizers.organizers[organizerIndex] = {
          ...organizers.organizers[organizerIndex],
          ...updatedData,
        };

        return HttpResponse.json(organizers.organizers[organizerIndex]);
      } else {
        return notFound();
      }
    },
  ),
  http.get(APIEndpoints.ClerkCustomerDetails, ({ params }) => {
    const oid = params?.oid as string | undefined;
    const details = customerDetails.find((cd) => cd.person.oid === oid);
    if (details) {
      return HttpResponse.json(details);
    } else {
      return notFound();
    }
  }),
  http.post(
    APIEndpoints.ClerkPersonContactUpdate,
    async ({ params, request }) => {
      const oid = params?.oid as string | undefined;
      const body = (await request.json()) as Record<string, string>;
      const details = customerDetails.find((cd) => cd.person.oid === oid);
      if (details) {
        Object.assign(details.person, body);

        return new HttpResponse(null, { status: 200 });
      } else {
        return notFound();
      }
    },
  ),
  http.post(
    APIEndpoints.ClerkCustomersSearch.split('?')[0],
    async ({ request }) => {
      const url = new URL(request.url);
      const body = (await request.json()) as {
        personQuery?: string;
        organizerId?: number;
        examDateId?: number;
        languageCode?: string;
        levelCode?: string;
        onlyNotIndividualised?: boolean;
      };

      const getNumberParam = (urlParam: string, fallback: number) => {
        const param = Number(url.searchParams.get(urlParam));

        return Number.isFinite(param) && param >= 0 ? param : fallback;
      };

      const page = getNumberParam('page', 0);
      const size = getNumberParam('size', 20);

      const personQuery = body.personQuery?.trim() ?? '';
      if (personQuery.length > 0 && personQuery.length <= 2) {
        return HttpResponse.json(
          {
            error:
              'When given the person query, it must have atleast three characters',
          },
          { status: 400 },
        );
      }

      const searchTerms = personQuery
        .toLowerCase()
        .split(/\s+/)
        .filter(Boolean);

      const matchesSearchTerms = (customer: (typeof allCustomers)[0]) => {
        if (searchTerms.length === 0) {
          return true;
        }

        const searchableText = [
          customer.person.oid,
          customer.person.firstName,
          customer.person.lastName,
          customer.person.email ?? '',
        ]
          .join(' ')
          .toLowerCase();

        return searchTerms.every((term) => searchableText.includes(term));
      };

      // As in the backend: not individualised, and has a registration.
      const matchesIndividualisation = (customer: (typeof allCustomers)[0]) =>
        !body.onlyNotIndividualised ||
        (customer.person.individualised !== true &&
          customer.registrationsCount > 0);

      const filtered = allCustomers
        .filter(matchesSearchTerms)
        .filter(matchesIndividualisation);
      const start = page * size;
      const paged = filtered.slice(start, start + size);
      const totalElements = filtered.length;
      const totalPages = size > 0 ? Math.ceil(totalElements / size) : 0;
      const sort = { empty: true, unsorted: true, sorted: false };

      return HttpResponse.json({
        content: paged,
        pageable: {
          sort,
          offset: start,
          pageNumber: page,
          pageSize: size,
          paged: true,
          unpaged: false,
        },
        last: totalPages === 0 ? true : page >= totalPages - 1,
        totalElements,
        totalPages,
        size,
        number: page,
        sort,
        first: page === 0,
        numberOfElements: paged.length,
        empty: paged.length === 0,
      });
    },
  ),
  http.post(
    '/organisaatio-service/rest/organisaatio/v3/findbyoids',
    async ({ request }) => {
      const requestBody = (await request.json()) as Array<string>;

      if (requestBody.length === 0) {
        return HttpResponse.json([]);
      } else if (requestBody.length === 1) {
        const oid = requestBody[0];
        const organization = findByOidsResponse.find((org) => org.oid === oid);
        if (organization) {
          return HttpResponse.json([organization]);
        }
      } else {
        // return all organizations by default for multiple oids
        return HttpResponse.json(findByOidsResponse);
      }
    },
  ),
  http.get(
    '/organisaatio-service/rest/organisaatio/v4/1.2.246.562.10.28646781493',
    () => {
      return HttpResponse.json(findByOidResponse);
    },
  ),
  http.get(APIEndpoints.OrganizerExamSession, ({ params, request }) => {
    const from = new URL(request.url).searchParams.get('from');
    const filteredExamSessions = examSessions.exam_sessions.filter(
      (session) =>
        session.organizer_oid === params.oid &&
        (!from || !dayjs(session.session_date).isBefore(dayjs(from), 'day')),
    );

    return HttpResponse.json({ exam_sessions: filteredExamSessions });
  }),
  http.get(
    APIEndpoints.Organizer + '/1.2.246.562.10.28646781493/examDates',
    () => {
      return HttpResponse.json(examDates);
    },
  ),
  http.get(APIEndpoints.OrganizerExamSession, ({ params, request }) => {
    const from = new URL(request.url).searchParams.get('from');
    const sessions = examSessions.exam_sessions.filter(
      (session) =>
        session.organizer_oid === params.oid &&
        (!from || !dayjs(session.session_date).isBefore(dayjs(from), 'day')),
    );

    return HttpResponse.json({ exam_sessions: sessions });
  }),
  http.get(`${APIEndpoints.OrganizerExamSession}/:id`, ({ params }) => {
    const examSession = clerkExamSessions.find(
      ({ id }) => id === Number(params.id),
    );

    return examSession ? HttpResponse.json(examSession) : notFound();
  }),
  http.get(APIEndpoints.ClerkExamDate, () =>
    HttpResponse.json(
      examDates.filter(
        (date) => !dayjs(date.examDate).isBefore(dayjs(), 'day'),
      ),
    ),
  ),
  http.put(`${APIEndpoints.ClerkExamDate}/:id`, async ({ params, request }) => {
    const examDate = examDates.find((date) => date.id === Number(params.id));
    if (!examDate) return notFound();
    const body = (await request.json()) as UpdateExamDateRequest;
    const sameLanguageLevel = (
      a: UpdateExamDateRequest['languages'][number],
      b: UpdateExamDateRequest['languages'][number],
    ) => a.languageCode === b.languageCode && a.levelCode === b.levelCode;
    if (
      examDate.examSessionCount > 0 &&
      (body.examDate !== examDate.examDate ||
        body.examType !== examDate.examType ||
        examDate.languages.some(
          (existing) =>
            !body.languages.some((requested) =>
              sameLanguageLevel(existing, requested),
            ),
        ) ||
        body.languages.some(
          (requested) =>
            !examDate.languages.some(
              (existing) => existing.languageCode === requested.languageCode,
            ),
        ))
    ) {
      return new HttpResponse(null, { status: 400 });
    }
    let nextLanguageId =
      Math.max(
        0,
        ...examDates.flatMap((date) =>
          date.languages.map((language) => language.id),
        ),
      ) + 1;
    const languages = body.languages.map(
      (language) =>
        examDate.languages.find((existing) =>
          sameLanguageLevel(existing, language),
        ) ?? {
          ...language,
          id: nextLanguageId++,
          evaluationStartDate: null,
          evaluationEndDate: null,
        },
    );
    Object.assign(examDate, {
      examDate: body.examDate,
      registrationStartDate: body.registrationStartDate,
      registrationEndDate: body.registrationEndDate,
      examType: body.examType,
      languages,
    });

    return HttpResponse.json(examDate);
  }),
  http.get(`${APIEndpoints.ClerkExamDate}/all`, () => {
    return HttpResponse.json(examDates);
  }),
  http.get(APIEndpoints.ClerkExamSessions, () =>
    HttpResponse.json([clerkExamSession]),
  ),
  http.get(APIEndpoints.ClerkExamSessionSummaries, ({ request }) => {
    const { searchParams } = new URL(request.url);
    const summaries = examSessions.exam_sessions
      .filter(
        (session) =>
          session.language_code === searchParams.get('language') &&
          session.level_code === searchParams.get('level'),
      )
      .sort(
        (a, b) => b.session_date.localeCompare(a.session_date) || a.id - b.id,
      )
      .map<ClerkExamSessionSummary>((session) => ({
        id: session.id,
        date: session.session_date,
        language: session.language_code,
        level: session.level_code,
        location: session.location.map((location) => ({
          lang: location.lang,
          name: location.name,
          streetAddress: location.street_address,
          postOffice: location.post_office,
          zip: location.zip,
          otherLocationInfo: location.other_location_info,
          extraInformation: location.extra_information ?? '',
        })),
      }));

    return HttpResponse.json(summaries);
  }),
  http.post(APIEndpoints.ClerkExamDate, async ({ request }) => {
    const body = (await request.json()) as Omit<
      ExamDateResponse,
      'id' | 'languages'
    > & {
      languages: Array<Omit<ExamDateLanguage, 'id'>>;
    };

    const {
      languages,
      examDate,
      registrationStartDate,
      registrationEndDate,
      examType,
    } = body;
    const newId = Math.max(...examDates.map((ed) => ed.id)) + 1;
    examDates.push({
      id: newId,
      examDate,
      languages:
        { [newId]: languages.map((l, index) => ({ id: index + 1, ...l })) }[
          newId
        ] ?? [],
      registrationStartDate,
      registrationEndDate,
      examType,
      examSessionCount: 0,
    });

    return HttpResponse.json({ id: newId, ...body });
  }),
  http.put(
    `${APIEndpoints.ClerkExamDate}/:examDateId/evaluation`,
    async ({ params, request }) => {
      const examDateId = Number(params.examDateId);
      const body = (await request.json()) as UpdateEvaluationRequest;
      const examDate = examDates.find((ed) => ed.id === examDateId);
      if (!examDate) {
        return new HttpResponse(null, { status: 404 });
      }

      examDate.languages.forEach((lang) => {
        const evaluation = body.evaluations.find(
          (e: LanguageEvaluation) => e.examDateLanguageId === lang.id,
        );
        if (evaluation) {
          lang.evaluationStartDate = evaluation.evaluationStartDate;
          lang.evaluationEndDate = evaluation.evaluationEndDate;
        }
      });

      return HttpResponse.json(examDate);
    },
  ),
  http.delete(`${APIEndpoints.ClerkExamDate}/:id`, ({ params }) => {
    const id = Number(params.id);
    const index = examDates.findIndex((ed) => ed.id === id);
    if (index === -1) {
      return notFound();
    }
    examDates.splice(index, 1);

    return new HttpResponse(null, { status: 200 });
  }),
  http.get(APIEndpoints.ClerkExamSession, ({ params }) => {
    const examSession = clerkExamSessions.find(
      ({ id }) => id === Number(params.id),
    );

    return HttpResponse.json(examSession ?? clerkExamSession);
  }),
  http.put(
    APIEndpoints.ClerkRegistrationMove,
    () => new HttpResponse(null, { status: 200 }),
  ),
  http.put(
    APIEndpoints.ClerkRegistrationCancel,
    () => new HttpResponse(null, { status: 200 }),
  ),
  http.get('/organisaatio-service/rest/organisaatio/v4/hae', () => {
    return HttpResponse.json(findOrganizations);
  }),
  http.get(APIEndpoints.ClerkPaymentReportExcel, ({ request }) => {
    const url = new URL(request.url);
    const from = url.searchParams.get('from');
    const to = url.searchParams.get('to');

    if (!from || !to) {
      return new HttpResponse(null, { status: 400 });
    }

    return new HttpResponse(new Blob(['mock-excel-content']), {
      status: 200,
      headers: {
        'Content-Type':
          'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        'Content-Disposition': `attachment; filename="YKI_tutkintomaksut_${from}_${to}.xlsx"`,
      },
    });
  }),
  http.get(APIEndpoints.ClerkStatisticsExcel, ({ request }) => {
    const url = new URL(request.url);
    const from = url.searchParams.get('from');
    const to = url.searchParams.get('to');

    if (!from || !to) {
      return new HttpResponse(null, { status: 400 });
    }

    return new HttpResponse(new Blob(['mock-excel-content']), {
      status: 200,
      headers: {
        'Content-Type':
          'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        'Content-Disposition': `attachment; filename="YKI_tilastot_${from}_${to}.xlsx"`,
      },
    });
  }),
  http.post(APIEndpoints.ClerkQuarantine, () =>
    HttpResponse.json({ success: true }),
  ),
  http.put(APIEndpoints.ClerkQuarantineById, () =>
    HttpResponse.json({ success: true }),
  ),
  http.delete(APIEndpoints.ClerkQuarantineById, ({ params }) => {
    const id = Number(params.id);
    const idx = activeQuarantines.findIndex((q) => q.id === id);
    if (idx !== -1) activeQuarantines.splice(idx, 1);

    return new HttpResponse(null, { status: 200 });
  }),
  http.get(APIEndpoints.ClerkQuarantine, () =>
    HttpResponse.json(activeQuarantines),
  ),
  http.get(APIEndpoints.ClerkQuarantineMatches, () =>
    HttpResponse.json(quarantineMatches),
  ),
  http.get(APIEndpoints.ClerkQuarantineReviews, () =>
    HttpResponse.json(quarantineReviews),
  ),
  http.put(
    APIEndpoints.ClerkQuarantineSetReview,
    async ({ params, request }) => {
      const requestBody = (await request.json()) as QuarantineReviewRequest;

      if (typeof requestBody.quarantined !== 'boolean') {
        return new HttpResponse(null, { status: 400 });
      }

      const id = Number(params.id);
      const regId = Number(params.regId);
      const idx = quarantineMatches.findIndex(
        (m) => m.id === id && m.registrationId === regId,
      );
      if (idx !== -1) quarantineMatches.splice(idx, 1);

      return new HttpResponse(null, { status: 200 });
    },
  ),
  http.post(APIEndpoints.AddClerkOrganizer, async ({ request }) => {
    const requestBody = (await request.json()) as Omit<
      ClerkOrganizerResponse,
      'id'
    >;
    organizers.organizers.push({
      ...requestBody,
      id: organizers.organizers.length + 1,
    });

    return HttpResponse.json({ success: true });
  }),
];
