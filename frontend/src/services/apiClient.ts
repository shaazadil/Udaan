// =============================================================================
// UDAAN AI — REST API CLIENT
// Centralized HTTP client connecting React frontend to Spring Boot backend
// =============================================================================

import type { ApiResponse } from '../types';

const BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080/api';

class ApiClient {
  private inFlightGets = new Map<string, Promise<unknown>>();

  private async parseResponse<T>(response: Response): Promise<T> {
    const rawText = await response.text();
    let json: ApiResponse<T> | null = null;

    if (rawText) {
      try {
        json = JSON.parse(rawText) as ApiResponse<T>;
      } catch {
        // Non-JSON response (e.g., proxy 502/503 or plain-text 429)
      }
    }

    if (response.status === 429) {
      const retryAfter = response.headers.get('Retry-After');
      const fallbackMsg = retryAfter
        ? `Rate limit reached. Please retry in ${retryAfter} seconds.`
        : 'Too many requests. Please wait a moment and try again.';
      throw new Error(json?.message || fallbackMsg);
    }

    if (!response.ok || !json || !json.success) {
      throw new Error(
        json?.message ||
          `HTTP ${response.status} ${response.statusText || 'Error'}`.trim()
      );
    }

    return json.data;
  }

  private async request<T>(endpoint: string, options: RequestInit = {}): Promise<T> {
    const url = `${BASE_URL}${endpoint}`;
    const headers = {
      'Content-Type': 'application/json',
      Accept: 'application/json',
      ...options.headers,
    };

    try {
      const response = await fetch(url, { ...options, headers });
      return await this.parseResponse<T>(response);
    } catch (error: any) {
      console.error(`API Error on ${options.method || 'GET'} ${endpoint}:`, error);
      throw error;
    }
  }

  // Generic HTTP helpers
  get<T>(endpoint: string): Promise<T> {
    const existing = this.inFlightGets.get(endpoint) as Promise<T> | undefined;
    if (existing) {
      return existing;
    }
    const req = this.request<T>(endpoint, { method: 'GET' }).finally(() => {
      this.inFlightGets.delete(endpoint);
    });
    this.inFlightGets.set(endpoint, req);
    return req;
  }

  post<T>(endpoint: string, body?: any): Promise<T> {
    return this.request<T>(endpoint, {
      method: 'POST',
      body: body ? JSON.stringify(body) : undefined,
    });
  }

  async postForm<T>(endpoint: string, formData: FormData): Promise<T> {
    const url = `${BASE_URL}${endpoint}`;
    try {
      const response = await fetch(url, {
        method: 'POST',
        headers: { Accept: 'application/json' },
        body: formData,
      });
      return await this.parseResponse<T>(response);
    } catch (error: any) {
      console.error(`API Form Error on POST ${endpoint}:`, error);
      throw error;
    }
  }

  put<T>(endpoint: string, body?: any): Promise<T> {
    return this.request<T>(endpoint, {
      method: 'PUT',
      body: body ? JSON.stringify(body) : undefined,
    });
  }

  patch<T>(endpoint: string, body?: any): Promise<T> {
    return this.request<T>(endpoint, {
      method: 'PATCH',
      body: body ? JSON.stringify(body) : undefined,
    });
  }

  delete<T>(endpoint: string): Promise<T> {
    return this.request<T>(endpoint, { method: 'DELETE' });
  }
}

export const apiClient = new ApiClient();
