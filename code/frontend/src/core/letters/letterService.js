import { apiClient } from '@shared/api/client.js';

const TEMPLATES = '/v1/letter-templates';
const LETTERS = '/v1/letters';

function data(res) {
  return res?.data !== undefined ? res.data : res;
}

/** The file name the server put in Content-Disposition, or the fallback. */
export function fileNameOf(res, fallback) {
  const header = res?.headers?.['content-disposition'] || '';
  const star = /filename\*=UTF-8''([^;]+)/i.exec(header);
  if (star) return decodeURIComponent(star[1]);
  const plain = /filename="?([^";]+)"?/i.exec(header);
  return plain ? plain[1] : fallback;
}

/**
 * A file download. A refused one (400, 404, 409) comes back as a blob holding the JSON error, which the shared
 * client would reduce to "Something went wrong"; it is read here so HR sees the server's reason, e.g. a field with
 * no value. 401 and 5xx still go through the client's own handling.
 */
const FILE = { responseType: 'blob', validateStatus: (s) => s < 300 || (s >= 400 && s < 500 && s !== 401) };

async function file(promise, fallback) {
  const res = await promise;
  if (res.status >= 400) {
    let body = {};
    try {
      body = JSON.parse(await res.data.text());
    } catch {
      body = {};
    }
    throw {
      code: body.code ?? 'VALIDATION_FAILED',
      message: body.message ?? 'The letter could not be made',
      fieldErrors: body.fieldErrors ?? {},
      traceId: body.traceId,
      status: res.status,
    };
  }
  return { blob: res.data, fileName: fileNameOf(res, fallback) };
}

function multipart(fields) {
  const form = new FormData();
  Object.entries(fields).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') form.append(k, v);
  });
  return form;
}

const MULTIPART = { headers: { 'Content-Type': 'multipart/form-data' } };

/** W-124.4: letter templates (Settings) and issued letters (Salary tab). */
export const letterService = {
  async types() {
    return data(await apiClient.get(`${TEMPLATES}/types`));
  },
  async list(letterType, includeRetired = false) {
    return data(await apiClient.get(TEMPLATES, { params: { letterType, includeRetired } }));
  },
  async get(id) {
    return data(await apiClient.get(`${TEMPLATES}/${id}`));
  },
  async createEditor(body) {
    return data(await apiClient.post(TEMPLATES, body));
  },
  async createWord(fileObj, fields) {
    return data(await apiClient.post(`${TEMPLATES}/word`, multipart({ file: fileObj, ...fields }), MULTIPART));
  },
  async update(id, body) {
    return data(await apiClient.put(`${TEMPLATES}/${id}`, body));
  },
  async replaceWord(id, fileObj) {
    return data(await apiClient.put(`${TEMPLATES}/${id}/word`, multipart({ file: fileObj }), MULTIPART));
  },
  async setLetterhead(id, fileObj) {
    return data(await apiClient.put(`${TEMPLATES}/${id}/letterhead`, multipart({ file: fileObj }), MULTIPART));
  },
  async removeLetterhead(id) {
    return data(await apiClient.delete(`${TEMPLATES}/${id}/letterhead`));
  },
  async copy(id) {
    return data(await apiClient.post(`${TEMPLATES}/${id}/copy`));
  },
  async retire(id) {
    return data(await apiClient.post(`${TEMPLATES}/${id}/retire`));
  },
  async restore(id) {
    return data(await apiClient.post(`${TEMPLATES}/${id}/restore`));
  },
  async remove(id) {
    return data(await apiClient.delete(`${TEMPLATES}/${id}`));
  },
  async sample(id) {
    return file(apiClient.get(`${TEMPLATES}/${id}/sample`, FILE), 'Sample.pdf');
  },
  async preview(body) {
    return file(apiClient.post(`${TEMPLATES}/preview`, body, FILE), 'Preview.pdf');
  },
  async wordFile(id) {
    return file(apiClient.get(`${TEMPLATES}/${id}/word`, FILE), 'Template.docx');
  },

  async previewLetter(body) {
    return file(apiClient.post(`${LETTERS}/preview`, body, FILE), 'Letter.pdf');
  },
  async issue(body) {
    return data(await apiClient.post(LETTERS, body));
  },
  async issued(letterType, subjectId) {
    return data(await apiClient.get(LETTERS, { params: { letterType, subjectId } }));
  },
  async link(id) {
    return data(await apiClient.get(`${LETTERS}/${id}/link`));
  },
  async send(id) {
    return data(await apiClient.post(`${LETTERS}/${id}/send`));
  },
};

/** Opens a PDF in a new tab, or saves any other file. */
export function showFile({ blob, fileName }) {
  if (typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') return;
  const url = URL.createObjectURL(blob);
  if (blob?.type === 'application/pdf') {
    window.open(url, '_blank', 'noopener');
  } else {
    const a = document.createElement('a');
    a.href = url;
    a.download = fileName;
    document.body.appendChild(a);
    a.click();
    a.remove();
  }
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
}
