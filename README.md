
# API Sentinel
### API Monitoring and Incident Management Platform

API Sentinel is a web-based API monitoring and incident management platform designed to monitor API endpoint availability, track response times, maintain monitoring history, and identify service failures through a centralized dashboard.

The application provides an intuitive interface for managing API monitors, executing endpoint health checks, viewing monitoring results, and tracking incidents.

## Features

- **Dashboard:** View API monitoring statistics and overall system health.
- **API Monitor Management:** Create, view, update, and manage API endpoint monitors.
- **Manual Health Checks:** Execute API endpoint checks using the Check Now functionality.
- **Response Time Tracking:** Measure and monitor API response times.
- **Monitoring History:** View previous endpoint check results.
- **Incident Management:** Track and manage incidents associated with API failures.
- **Analytics:** Visualize API performance and monitoring trends.
- **Settings:** Manage application monitoring and configuration preferences.
- **REST API Integration:** Connect the frontend with the Spring Boot backend.
- **Database Persistence:** Store monitor details, check results, incidents, and application data in MySQL.

## Technology Stack

### Frontend
- React
- TypeScript
- TanStack Start
- TanStack Router
- Vite
- Tailwind CSS
- shadcn/ui
- Recharts

### Backend
- Java
- Spring Boot
- Spring Data JPA
- Spring Security
- REST APIs
- Maven
- Flyway Database Migration

### Database
- MySQL

### Development Tools
- Visual Studio Code
- IntelliJ IDEA
- Git and GitHub
- Node.js and npm

## System Architecture

API Sentinel follows a frontend-backend architecture consisting of three major components:

1. **Frontend:** Provides the user interface for managing API monitors, executing health checks, and viewing monitoring information.
2. **Backend:** Spring Boot exposes REST endpoints, processes monitoring requests, performs API health checks, and manages application logic.
3. **Database:** MySQL stores monitor configurations, check history, incidents, and related application data.

The frontend communicates with the backend through HTTP REST APIs.

## Project Structure

```text
API-Sentinel/
│
├── backend/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/
│   │   │   └── resources/
│   │   └── test/
│   └── pom.xml
│
├── public/
│
├── src/
│   ├── components/
│   ├── hooks/
│   ├── lib/
│   ├── routes/
│   ├── services/
│   ├── styles.css
│   └── start.ts
│
├── package.json
├── bun.lock
├── package-lock.json
└── README.md
```

## Prerequisites

Make sure the following software is installed:

- Node.js and npm
- Java JDK compatible with the backend configuration
- MySQL Server
- Maven (or the Maven Wrapper, if included)

## Installation and Setup

### 1. Clone the Repository

```bash
git clone https://github.com/Vini07Dsouza/API-Sentinel.git
cd API-Sentinel
```

### 2. Configure the Database

Create a MySQL database:

```sql
CREATE DATABASE api_sentinel;
```

Configure the database connection using the environment variables required by the backend configuration.

Do not commit database passwords or other sensitive credentials.

### 3. Start the Backend

Navigate to the backend directory:

```bash
cd backend
```

Run the Spring Boot application:

```bash
mvn spring-boot:run
```

The backend runs at:

```text
http://localhost:8080
```

### 4. Start the Frontend

Open another terminal in the project root directory.

Install the dependencies:

```bash
npm install
```

Create a local `.env.local` file in the project root and configure the backend API URL:

```env
VITE_API_BASE_URL=http://localhost:8080
```

Start the frontend development server:

```bash
npm run dev
```

Open the local URL displayed in the terminal. It is typically:

```text
http://localhost:5173
```

## Running Tests

### Frontend Tests

```bash
npm test
```

### Backend Tests

Navigate to the backend directory and execute:

```bash
mvn test
```

## Application Workflow

1. Open the API Sentinel dashboard.
2. Create and configure an API monitor.
3. Execute a manual health check using the Check Now option.
4. The backend sends an HTTP request to the configured API endpoint.
5. The response status and response time are processed.
6. Monitoring results are stored in the MySQL database.
7. The frontend displays monitoring results and available analytics.
8. Incidents can be reviewed and managed through the incident management interface.

## Future Enhancements

- Automated scheduled API monitoring.
- Advanced alerting and notification integrations.
- Enhanced analytics and reporting.
- Authentication and role-based access control.
- Improved monitoring scalability and resilience.

## Author

**Vinisha Dsouza**

Master of Computer Applications (MCA)

## GitHub Repository

[API Sentinel – GitHub Repository](https://github.com/Vini07Dsouza/API-Sentinel)

---

### API Sentinel
**Monitor. Detect. Respond.**
